package com.tea.agent.module.policy;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.common.PageResult;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.PolicyClause;
import com.tea.agent.entity.PolicyDocument;
import com.tea.agent.infra.EventBus;
import com.tea.agent.infra.data.PdfTextExtractor;
import com.tea.agent.mapper.PolicyClauseMapper;
import com.tea.agent.mapper.PolicyDocumentMapper;
import com.tea.agent.module.ai.AiService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 制度域：上传 → 抽取 → 人工修正 → 发布/回滚 → 合规预检 / 解释（RAG 降级版） */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolicyService {

    private final PolicyDocumentMapper docMapper;
    private final PolicyClauseMapper clauseMapper;
    private final PolicyExtractor extractor;
    private final PolicyEngine engine;
    private final AiService ai;
    private final EventBus eventBus;
    private final AppProps props;
    private final PdfTextExtractor pdfTextExtractor;

    // ---------------- 制度文件 ----------------

    public PageResult<Map<String, Object>> listDocuments(int page, int size) {
        var p = docMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<PolicyDocument>lambdaQuery().orderByDesc(PolicyDocument::getCreatedAt));
        return PageResult.of(p.getRecords().stream().map(this::docView).toList(), p.getTotal(), page, size);
    }

    public Map<String, Object> getDocument(Long id) {
        PolicyDocument doc = requireDoc(id);
        Map<String, Object> m = docView(doc);
        m.put("clauses", clauseMapper.selectList(Wrappers.<PolicyClause>lambdaQuery()
                .eq(PolicyClause::getDocId, id).eq(PolicyClause::getVersionNo, doc.getCurrentVersion())
                .orderByAsc(PolicyClause::getSeq)).stream().map(this::clauseView).toList());
        return m;
    }

    @Transactional
    public Map<String, Object> upload(MultipartFile file, String title, LocalDate effectiveFrom, String scope) {
        UserContext.requireRole("TENANT_ADMIN", "PLATFORM_ADMIN");
        if (file == null || file.isEmpty()) {
            throw BizException.param("文件不能为空");
        }
        String name = file.getOriginalFilename() == null ? "policy.txt" : file.getOriginalFilename();
        String lower = name.toLowerCase();
        if (!(lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".docx") || lower.endsWith(".pdf"))) {
            throw BizException.of(ErrorCode.FILE_TYPE_UNSUPPORTED, "支持 .txt / .md / .docx / .pdf（PDF 走文本层解析）");
        }
        String text = readText(file, lower);
        if (text.isBlank()) {
            throw BizException.param("文件内容为空");
        }

        String stored = saveFile(file, "policy");

        PolicyDocument doc = new PolicyDocument();
        doc.setTenantId(UserContext.tenantId());
        doc.setTitle(title == null || title.isBlank() ? name : title);
        doc.setFileName(name);
        doc.setFileUrl(stored);
        doc.setStatus("EXTRACTING");
        doc.setCurrentVersion(0);
        doc.setEffectiveFrom(effectiveFrom == null ? LocalDate.now() : effectiveFrom);
        doc.setScope(scope == null ? "ALL" : scope);
        docMapper.insert(doc);

        extractAndStore(doc, text);
        eventBus.publish(EventBus.EventTypes.POLICY_EXTRACT, Map.of("docId", doc.getId(), "clauses", doc.getClauseCount()));
        return D.map("docId", doc.getId(), "status", doc.getStatus(), "taskId", "ex-" + doc.getId());
    }

    private void extractAndStore(PolicyDocument doc, String text) {
        int version = doc.getCurrentVersion() == null || doc.getCurrentVersion() == 0 ? 1 : doc.getCurrentVersion() + 1;
        List<Map<String, Object>> clauses = null;

        String sys = "你是企业差旅制度解析器。把制度文本拆成条款，输出 JSON 数组，每项字段："
                + "seq(int), text(原文), category(HOTEL/AIRFARE/MEAL/TRANSPORT 或 null), "
                + "confidence(0~1), needsReview(bool), sourceRef{page,paragraph}, "
                + "ruleDsl{code,category,when{cityLevel[],tripType[]},limit{field,op,value,currency},action,message} 或 null。"
                + "只输出 JSON 数组，不要解释。";
        String raw = ai.chatOrNull(sys, text.length() > 12000 ? text.substring(0, 12000) : text);
        if (raw != null) {
            clauses = extractor.normalizeAiResult(raw);
            if (clauses.isEmpty()) {
                log.warn("[policy] AI 抽取为空，降级正则");
            }
        }
        if (clauses == null || clauses.isEmpty()) {
            clauses = extractor.extractByRule(text);
        }
        if (clauses.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "未能从文件中抽取到条款，请检查内容");
        }

        for (Map<String, Object> c : clauses) {
            PolicyClause pc = new PolicyClause();
            pc.setTenantId(UserContext.tenantId());
            pc.setDocId(doc.getId());
            pc.setVersionNo(version);
            pc.setSeq(intOf(c.get("seq"), 1));
            pc.setText(String.valueOf(c.getOrDefault("text", "")));
            Object dsl = c.get("ruleDsl");
            pc.setRuleDsl(dsl instanceof Map ? Json.write(dsl) : null);
            pc.setConfidence(c.get("confidence") == null ? new BigDecimal("0.6")
                    : new BigDecimal(String.valueOf(c.get("confidence"))));
            pc.setSourceRef(c.get("sourceRef") instanceof Map ? Json.write(c.get("sourceRef")) : "{\"page\":1,\"paragraph\":1}");
            pc.setCategory(c.get("category") == null ? null : String.valueOf(c.get("category")));
            pc.setEnabled(dsl instanceof Map);
            pc.setNeedsReview(Boolean.TRUE.equals(c.get("needsReview")) || pc.getConfidence().compareTo(new BigDecimal("0.8")) < 0);
            clauseMapper.insert(pc);
        }
        doc.setCurrentVersion(version);
        doc.setStatus("READY");
        doc.setClauseCount(clauses.size());
        doc.setExtractedAt(LocalDateTime.now());
        docMapper.updateById(doc);
    }

    public Map<String, Object> extraction(Long id) {
        PolicyDocument doc = requireDoc(id);
        List<PolicyClause> clauses = clauses(doc.getId(), doc.getCurrentVersion());
        int needReview = (int) clauses.stream().filter(c -> Boolean.TRUE.equals(c.getNeedsReview())).count();
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("docId", doc.getId());
        data.put("status", doc.getStatus());
        data.put("versionNo", doc.getCurrentVersion());
        data.put("clauses", clauses.stream().map(this::clauseView).toList());
        data.put("stats", D.map("total", clauses.size(), "autoPassed", clauses.size() - needReview, "needReview", needReview));
        return data;
    }

    @Transactional
    public Map<String, Object> updateExtraction(Long id, List<Map<String, Object>> incoming) {
        UserContext.requireRole("TENANT_ADMIN", "PLATFORM_ADMIN");
        PolicyDocument doc = requireDoc(id);
        if (incoming == null || incoming.isEmpty()) {
            throw BizException.param("clauses 不能为空");
        }
        List<PolicyClause> current = clauses(doc.getId(), doc.getCurrentVersion());
        Map<Long, PolicyClause> byId = new LinkedHashMap<>();
        current.forEach(c -> byId.put(c.getId(), c));

        int version = doc.getCurrentVersion();
        if ("PUBLISHED".equals(doc.getStatus())) {
            version = doc.getCurrentVersion() + 1;
            for (PolicyClause c : current) {
                PolicyClause copy = new PolicyClause();
                copy.setTenantId(c.getTenantId());
                copy.setDocId(c.getDocId());
                copy.setVersionNo(version);
                copy.setSeq(c.getSeq());
                copy.setText(c.getText());
                copy.setRuleDsl(c.getRuleDsl());
                copy.setConfidence(c.getConfidence());
                copy.setSourceRef(c.getSourceRef());
                copy.setEnabled(c.getEnabled());
                copy.setNeedsReview(c.getNeedsReview());
                copy.setCategory(c.getCategory());
                clauseMapper.insert(copy);
            }
        }

        for (Map<String, Object> item : incoming) {
            Long clauseId = item.get("clauseId") == null ? null : Long.valueOf(String.valueOf(item.get("clauseId")));
            PolicyClause target = byId.get(clauseId);
            if (target == null) {
                continue;
            }
            PolicyClause patch = new PolicyClause();
            patch.setId("PUBLISHED".equals(doc.getStatus()) ? findCopyId(doc.getId(), version, target.getSeq()) : clauseId);
            if (patch.getId() == null) {
                continue;
            }
            Object dsl = item.get("ruleDsl");
            patch.setRuleDsl(dsl instanceof Map ? Json.write(dsl) : null);
            Object enabled = item.get("enabled");
            patch.setEnabled(enabled == null ? (dsl instanceof Map) : Boolean.parseBoolean(String.valueOf(enabled)));
            policyPatch(patch, target);
        }

        doc.setCurrentVersion(version);
        doc.setStatus("READY");
        docMapper.updateById(doc);
        return D.map("versionId", doc.getId() + "-" + version, "status", doc.getStatus(), "versionNo", version);
    }

    private void policyPatch(PolicyClause patch, PolicyClause src) {
        if (patch.getRuleDsl() == null) {
            patch.setRuleDsl(src.getRuleDsl());
        }
        if (patch.getEnabled() == null) {
            patch.setEnabled(src.getEnabled());
        }
        clauseMapper.updateById(patch);
    }

    private Long findCopyId(Long docId, int version, Integer seq) {
        PolicyClause c = clauseMapper.selectOne(Wrappers.<PolicyClause>lambdaQuery()
                .eq(PolicyClause::getDocId, docId).eq(PolicyClause::getVersionNo, version)
                .eq(PolicyClause::getSeq, seq).last("limit 1"));
        return c == null ? null : c.getId();
    }

    public Map<String, Object> retryExtraction(Long id) {
        PolicyDocument doc = requireDoc(id);
        String text = readStoredText(doc);
        extractAndStore(doc, text);
        return D.map("docId", id, "status", doc.getStatus(), "versionNo", doc.getCurrentVersion());
    }

    @Transactional
    public Map<String, Object> publish(Long id) {
        UserContext.requireRole("TENANT_ADMIN", "PLATFORM_ADMIN");
        PolicyDocument doc = requireDoc(id);
        List<PolicyClause> clauses = clauses(doc.getId(), doc.getCurrentVersion());
        if (clauses.isEmpty()) {
            throw BizException.of(ErrorCode.RULE_NOT_PUBLISHED, "没有可发布的条款");
        }
        detectConflict(clauses);
        doc.setStatus("PUBLISHED");
        docMapper.updateById(doc);
        eventBus.publish(EventBus.EventTypes.POLICY_PUBLISHED, Map.of("docId", id, "versionNo", doc.getCurrentVersion()));
        long ruleCount = clauses.stream().filter(c -> c.getRuleDsl() != null && !Boolean.FALSE.equals(c.getEnabled())).count();
        return D.map("versionNo", doc.getCurrentVersion(), "effectiveAt", LocalDateTime.now().toString(), "ruleCount", ruleCount);
    }

    /** 同 category + 同 cityLevel 区间、limit 不同 → 规则冲突 */
    private void detectConflict(List<PolicyClause> clauses) {
        Map<String, String> limitByKey = new LinkedHashMap<>();
        for (PolicyClause c : clauses) {
            if (c.getRuleDsl() == null) {
                continue;
            }
            Map<String, Object> dsl = Json.read(c.getRuleDsl(), new TypeReference<>() {
            });
            Object cat = dsl.get("category");
            Map<String, Object> when = dsl.get("when") instanceof Map ? cast(dsl.get("when")) : Map.of();
            Object limit = dsl.get("limit") instanceof Map ? cast(dsl.get("limit")).get("value") : null;
            String key = cat + "|" + when.get("cityLevel") + "|" + when.get("tripType");
            String value = String.valueOf(limit);
            String exists = limitByKey.get(key);
            if (exists != null && !exists.equals(value)) {
                throw BizException.of(ErrorCode.RULE_CONFLICT,
                        "规则冲突：同一类别/城市区间存在不同限额（" + cat + " / " + when.get("cityLevel")
                                + "： " + exists + " vs " + value + "）");
            }
            limitByKey.put(key, value);
        }
    }

    @Transactional
    public Map<String, Object> rollback(Integer targetVersion) {
        UserContext.requireRole("TENANT_ADMIN", "PLATFORM_ADMIN");
        PolicyDocument doc = docMapper.selectList(Wrappers.<PolicyDocument>lambdaQuery()
                .eq(PolicyDocument::getStatus, "PUBLISHED").last("limit 1")).stream().findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.RULE_NOT_PUBLISHED, "没有已发布的制度"));
        List<PolicyClause> source = clauses(doc.getId(), targetVersion);
        if (source.isEmpty()) {
            throw BizException.param("目标版本不存在: " + targetVersion);
        }
        int newVersion = doc.getCurrentVersion() + 1;
        for (PolicyClause c : source) {
            PolicyClause copy = new PolicyClause();
            copy.setTenantId(c.getTenantId());
            copy.setDocId(c.getDocId());
            copy.setVersionNo(newVersion);
            copy.setSeq(c.getSeq());
            copy.setText(c.getText());
            copy.setRuleDsl(c.getRuleDsl());
            copy.setConfidence(c.getConfidence());
            copy.setSourceRef(c.getSourceRef());
            copy.setEnabled(c.getEnabled());
            copy.setNeedsReview(c.getNeedsReview());
            copy.setCategory(c.getCategory());
            clauseMapper.insert(copy);
        }
        doc.setCurrentVersion(newVersion);
        doc.setStatus("PUBLISHED");
        docMapper.updateById(doc);
        return D.map("versionNo", newVersion, "from", targetVersion);
    }

    public Map<String, Object> listRules(Integer version, String code, Boolean enabled) {
        var q = Wrappers.<PolicyClause>lambdaQuery().isNotNull(PolicyClause::getRuleDsl)
                .orderByAsc(PolicyClause::getCategory).orderByAsc(PolicyClause::getSeq);
        if (version != null) {
            q.eq(PolicyClause::getVersionNo, version);
        }
        if (enabled != null) {
            q.eq(PolicyClause::getEnabled, enabled);
        }
        List<Map<String, Object>> list = clauseMapper.selectList(q).stream()
                .map(this::clauseView)
                .filter(m -> code == null || String.valueOf(m.get("ruleCode")).contains(code))
                .toList();
        return D.map("list", list, "total", list.size());
    }

    public Map<String, Object> updateRule(Long id, Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN", "PLATFORM_ADMIN");
        PolicyClause c = clauseMapper.selectById(id);
        if (c == null) {
            throw BizException.param("规则不存在");
        }
        if (body.get("ruleDsl") instanceof Map<?, ?> dsl) {
            c.setRuleDsl(Json.write(dsl));
        }
        if (body.get("enabled") != null) {
            c.setEnabled(Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        }
        clauseMapper.updateById(c);
        return clauseView(c);
    }

    public Map<String, Object> listVersions() {
        List<PolicyDocument> docs = docMapper.selectList(Wrappers.<PolicyDocument>lambdaQuery()
                .orderByDesc(PolicyDocument::getCreatedAt));
        List<Map<String, Object>> list = new ArrayList<>();
        for (PolicyDocument d : docs) {
            List<PolicyClause> all = clauseMapper.selectList(Wrappers.<PolicyClause>lambdaQuery()
                    .eq(PolicyClause::getDocId, d.getId()));
            Map<Integer, Long> byVersion = all.stream()
                    .collect(java.util.stream.Collectors.groupingBy(PolicyClause::getVersionNo,
                            java.util.stream.Collectors.counting()));
            byVersion.forEach((v, cnt) -> list.add(D.map(
                    "docId", d.getId(), "title", d.getTitle(), "versionNo", v,
                    "ruleCount", cnt, "status", d.getStatus(),
                    "current", v.equals(d.getCurrentVersion()),
                    "publishedAt", d.getExtractedAt() == null ? null : d.getExtractedAt().toString())));
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("versionNo"))));
        return D.map("list", list);
    }

    // ---------------- 判定 ----------------

    public Map<String, Object> check(Long employeeId, String tripType, String cityLevel,
                                     List<Map<String, Object>> items) {
        List<PolicyClause> clauses = publishedClauses();
        List<PolicyEngine.CheckItem> parsed = new ArrayList<>();
        for (Map<String, Object> it : items) {
            parsed.add(new PolicyEngine.CheckItem(
                    String.valueOf(it.get("category")),
                    Money.of(String.valueOf(it.get("amount"))),
                    String.valueOf(it.getOrDefault("currency", "CNY")),
                    it.get("date") == null ? null : String.valueOf(it.get("date"))));
        }
        Map<String, Object> result = engine.check(clauses, tripType, cityLevel, parsed, "CNY");
        result.put("employeeId", employeeId);
        return result;
    }

    /** 政策解释：关键词召回 + LLM 改写（无 key 时直接返回条款原文），必带引用 */
    public Map<String, Object> explain(String question, Map<String, Object> context) {
        List<PolicyClause> all = publishedClauses();
        List<PolicyClause> top = retrieve(all, question, 5);
        List<Map<String, Object>> citations = top.stream().map(this::citation).toList();

        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        if (top.isEmpty()) {
            data.put("answer", "未在制度中找到依据，建议联系财务或 HR 确认。");
            data.put("citations", List.of());
            data.put("confidence", 0.0);
            data.put("degraded", true);
            return data;
        }
        String ctx = context == null ? "" : Json.write(context);
        String sys = "你是企业差旅制度问答助手。只依据给定条款回答，不要编造。回答 60 字以内。";
        String user = "问题：" + question + "\n上下文：" + ctx + "\n条款：\n"
                + top.stream().map(c -> "- " + c.getText()).collect(java.util.stream.Collectors.joining("\n"));
        String answer = ai.chatOrNull(sys, user);
        boolean degraded = answer == null;
        if (degraded) {
            answer = top.get(0).getText();
        }
        data.put("answer", answer);
        data.put("citations", citations);
        data.put("confidence", degraded ? 0.6 : 0.88);
        data.put("degraded", degraded);
        return data;
    }

    public List<PolicyClause> publishedClauses() {
        List<PolicyDocument> docs = docMapper.selectList(Wrappers.<PolicyDocument>lambdaQuery()
                .eq(PolicyDocument::getStatus, "PUBLISHED"));
        List<PolicyClause> out = new ArrayList<>();
        for (PolicyDocument d : docs) {
            out.addAll(clauses(d.getId(), d.getCurrentVersion()));
        }
        return out;
    }

    private List<PolicyClause> retrieve(List<PolicyClause> all, String question, int topK) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        List<PolicyClause> scored = new ArrayList<>(all);
        scored.sort(Comparator.comparingDouble((PolicyClause c) -> -score(c.getText(), question)));
        return scored.stream().limit(topK).filter(c -> score(c.getText(), question) > 0).toList();
    }

    /** 中文无分词：用 2-gram 命中率做轻量 BM25 替代 */
    private double score(String text, String q) {
        if (text == null) {
            return 0;
        }
        int hit = 0;
        int total = 0;
        for (int i = 0; i + 1 < q.length(); i++) {
            String gram = q.substring(i, i + 2);
            if (gram.trim().isEmpty()) {
                continue;
            }
            total++;
            if (text.contains(gram)) {
                hit++;
            }
        }
        return total == 0 ? 0 : (double) hit / total;
    }

    private Map<String, Object> citation(PolicyClause c) {
        Map<String, Object> ref = c.getSourceRef() == null ? Map.of()
                : Json.read(c.getSourceRef(), new TypeReference<>() {
        });
        return D.map("docId", c.getDocId(), "versionNo", c.getVersionNo(),
                "page", ref.getOrDefault("page", 1), "paragraph", ref.getOrDefault("paragraph", 1),
                "text", c.getText());
    }

    // ---------------- 工具方法 ----------------

    public List<PolicyClause> clauses(Long docId, Integer version) {
        return clauseMapper.selectList(Wrappers.<PolicyClause>lambdaQuery()
                .eq(PolicyClause::getDocId, docId).eq(PolicyClause::getVersionNo, version)
                .orderByAsc(PolicyClause::getSeq));
    }

    private PolicyDocument requireDoc(Long id) {
        PolicyDocument doc = docMapper.selectById(id);
        if (doc == null) {
            throw BizException.param("制度文件不存在: " + id);
        }
        return doc;
    }

    private Map<String, Object> docView(PolicyDocument d) {
        return D.map("docId", d.getId(), "title", d.getTitle(), "fileName", d.getFileName(),
                "fileUrl", d.getFileUrl(), "status", d.getStatus(),
                "currentVersion", d.getCurrentVersion(), "clauseCount", d.getClauseCount(),
                "effectiveFrom", d.getEffectiveFrom() == null ? null : d.getEffectiveFrom().toString(),
                "scope", d.getScope(), "createdAt", d.getCreatedAt() == null ? null : d.getCreatedAt().toString());
    }

    private Map<String, Object> clauseView(PolicyClause c) {
        Object dsl = c.getRuleDsl() == null ? null : Json.read(c.getRuleDsl(), new TypeReference<>() {
        });
        return D.map("clauseId", c.getId(), "seq", c.getSeq(), "text", c.getText(),
                "category", c.getCategory(),
                "sourceRef", c.getSourceRef() == null ? Map.of() : Json.read(c.getSourceRef(), new TypeReference<>() {
                }),
                "confidence", c.getConfidence() == null ? null : c.getConfidence().doubleValue(),
                "ruleDsl", dsl,
                "ruleCode", dsl instanceof Map ? ((Map<?, ?>) dsl).get("code") : null,
                "needsReview", c.getNeedsReview(), "enabled", c.getEnabled(), "versionNo", c.getVersionNo());
    }

    private String readText(MultipartFile file, String lower) {
        try {
            if (lower.endsWith(".pdf")) {
                String pdfText = pdfTextExtractor.fromMultipart(file);
                if (pdfText == null || pdfText.isBlank()) {
                    throw BizException.param("PDF 无可提取文本层（可能是扫描件），请转成 docx/txt 后重试");
                }
                return pdfText;
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.param("PDF 解析失败: " + e.getMessage());
        }
        try (InputStream in = file.getInputStream()) {
            if (lower.endsWith(".docx")) {
                XWPFDocument doc = new XWPFDocument(in);
                try (XWPFWordExtractor ex = new XWPFWordExtractor(doc)) {
                    return ex.getText();
                }
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw BizException.param("文件读取失败: " + e.getMessage());
        }
    }

    private String saveFile(MultipartFile file, String sub) {
        try {
            Path dir = Paths.get(props.getStorage().getUploadDir(), sub).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            String ext = "";
            String name = file.getOriginalFilename();
            if (name != null && name.contains(".")) {
                ext = name.substring(name.lastIndexOf('.'));
            }
            Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + ext);
            file.transferTo(target.toFile());
            return target.toString();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "文件保存失败: " + e.getMessage());
        }
    }

    private String readStoredText(PolicyDocument doc) {
        try {
            String origin = doc.getFileUrl();
            if (origin == null) {
                return doc.getTitle();
            }
            Path p = Paths.get(origin);
            if (!Files.exists(p)) {
                return doc.getTitle();
            }
            if (origin.toLowerCase().endsWith(".docx")) {
                try (InputStream in = Files.newInputStream(p); XWPFDocument d = new XWPFDocument(in)) {
                    return new String(new XWPFWordExtractor(d).getText());
                }
            }
            return Files.readString(p);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "原文读取失败: " + e.getMessage());
        }
    }

    private int intOf(Object o, int def) {
        try {
            return o == null ? def : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Object o) {
        return (Map<String, Object>) o;
    }
}