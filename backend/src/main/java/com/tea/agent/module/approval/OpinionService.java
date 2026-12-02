package com.tea.agent.module.approval;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.ApprovalItem;
import com.tea.agent.entity.ApprovalOpinion;
import com.tea.agent.entity.Employee;
import com.tea.agent.entity.OpinionTemplate;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.ApprovalItemMapper;
import com.tea.agent.mapper.ApprovalOpinionMapper;
import com.tea.agent.mapper.EmployeeMapper;
import com.tea.agent.mapper.OpinionTemplateMapper;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 意见：三端共享的独立资源（不是 remark 字段）。
 * 关键点：可见性服务端过滤、回复链深度 ≤2、软删留痕、模板变量渲染、@提及定向通知。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OpinionService {

    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*}}");
    private static final List<String> VISIBILITIES = List.of("PUBLIC", "APPROVER_ONLY", "FINANCE_ONLY", "PRIVATE");

    private final ApprovalOpinionMapper opinionMapper;
    private final OpinionTemplateMapper templateMapper;
    private final ApprovalItemMapper itemMapper;
    private final EmployeeMapper employeeMapper;
    private final EventBus eventBus;
    private final CacheOps cache;
    private final AppProps props;

    // ---------------- 意见 CRUD ----------------

    public Map<String, Object> create(String bizType, Long bizId, String action, Map<String, Object> body) {
        String content = body.get("content") == null ? null : String.valueOf(body.get("content"));
        if (content != null && content.length() > 1000) {
            throw BizException.param("意见正文不超过 1000 字");
        }
        String act = action == null ? str(body.get("action"), "COMMENT") : action;
        boolean opinionRequired = List.of("REJECT", "RETURN", "TRANSFER", "ADD_SIGN", "HOLD").contains(act);
        if (opinionRequired && (content == null || content.trim().length() < 5)) {
            throw BizException.param("驳回/退回/转交/加签必须填写意见（≥5 字）");
        }

        Long parentId = body.get("parentId") == null ? null : Long.valueOf(String.valueOf(body.get("parentId")));
        ApprovalOpinion parent = parentId == null ? null : opinionMapper.selectById(parentId);
        String visibility = str(body.get("visibility"), parent == null ? "PUBLIC" : parent.getVisibility());
        if (!VISIBILITIES.contains(visibility)) {
            throw BizException.param("visibility 非法：" + visibility);
        }
        if (parent != null && VISIBILITIES.indexOf(visibility) < VISIBILITIES.indexOf(parent.getVisibility())) {
            throw BizException.of(ErrorCode.OPINION_FORBIDDEN, "回复不能放宽可见性（只能继承或收窄）");
        }

        Long templateId = body.get("templateId") == null ? null : Long.valueOf(String.valueOf(body.get("templateId")));
        if (content == null && templateId != null) {
            content = render(templateId, body.get("context") instanceof Map ? cast(body.get("context")) : Map.of());
        }

        UserContext.UserInfo me = UserContext.get();
        ApprovalOpinion o = new ApprovalOpinion();
        o.setTenantId(me.tenantId());
        o.setBizType(bizType);
        o.setBizId(bizId);
        o.setNode(str(body.get("node"), null));
        o.setAuthorId(me.userId());
        o.setAuthorName(me.name());
        o.setAuthorRole(me.role());
        o.setAction(act);
        o.setContent(content);
        o.setVisibility(visibility);
        o.setParentId(parentId);
        o.setRootId(parent == null ? null : (parent.getRootId() == null ? parent.getId() : parent.getRootId()));
        o.setDepth(parent == null ? 0 : Math.min(2, (parent.getDepth() == null ? 0 : parent.getDepth()) + 1));
        o.setAttachmentsJson(Json.write(body.getOrDefault("attachments", List.of())));
        o.setMentionsJson(Json.write(body.getOrDefault("mentionUserIds", List.of())));
        o.setTemplateId(templateId);
        o.setRevision(1);
        opinionMapper.insert(o);

        Map<String, Object> payload = D.map("opinionId", o.getId(), "bizType", bizType, "bizId", bizId,
                "authorName", o.getAuthorName(), "visibility", visibility);
        eventBus.publish(parent == null ? EventBus.EventTypes.OPINION_CREATED : EventBus.EventTypes.OPINION_REPLIED, payload);
        Object mentions = body.get("mentionUserIds");
        if (mentions instanceof List<?> l && !l.isEmpty()) {
            eventBus.publish(EventBus.EventTypes.OPINION_MENTION, D.map("opinionId", o.getId(), "mentions", l));
        }
        return D.map("opinionId", o.getId(), "rootId", o.getRootId() == null ? o.getId() : o.getRootId(),
                "depth", o.getDepth(), "visibility", visibility,
                "createdAt", o.getCreatedAt() == null ? LocalDateTime.now().toString() : o.getCreatedAt().toString());
    }

    public List<Map<String, Object>> list(String bizType, Long bizId, String visibility, int page, int size) {
        var q = Wrappers.<ApprovalOpinion>lambdaQuery()
                .eq(ApprovalOpinion::getBizType, bizType).eq(ApprovalOpinion::getBizId, bizId)
                .isNull(ApprovalOpinion::getDeletedAt)
                .eq(visibility != null, ApprovalOpinion::getVisibility, visibility)
                .orderByAsc(ApprovalOpinion::getCreatedAt);
        List<ApprovalOpinion> all = opinionMapper.selectList(q);
        UserContext.UserInfo me = UserContext.get();
        List<Map<String, Object>> visible = all.stream()
                .filter(o -> canSee(o, me))
                .skip((long) Math.max(page - 1, 0) * size)
                .limit(size)
                .map(o -> view(o, me))
                .toList();
        return visible;
    }

    public Map<String, Object> thread(Long id) {
        ApprovalOpinion root = opinionMapper.selectById(id);
        if (root == null || root.getDeletedAt() != null) {
            throw BizException.of(ErrorCode.OPINION_NOT_FOUND);
        }
        UserContext.UserInfo me = UserContext.get();
        if (!canSee(root, me)) {
            throw BizException.of(ErrorCode.OPINION_FORBIDDEN);
        }
        Long rootId = root.getRootId() == null ? root.getId() : root.getRootId();
        List<ApprovalOpinion> all = opinionMapper.selectList(Wrappers.<ApprovalOpinion>lambdaQuery()
                .and(w -> w.eq(ApprovalOpinion::getId, rootId).or().eq(ApprovalOpinion::getRootId, rootId))
                .orderByAsc(ApprovalOpinion::getCreatedAt));
        return D.map("rootId", rootId, "items", all.stream()
                .filter(o -> canSee(o, me))
                .map(o -> view(o, me)).toList());
    }

    public Map<String, Object> update(Long id, String content) {
        ApprovalOpinion o = requireOpinion(id);
        if (!o.getAuthorId().equals(UserContext.userId())) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能编辑自己的意见");
        }
        if (o.getCreatedAt() != null && o.getCreatedAt().plusMinutes(15).isBefore(LocalDateTime.now())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "超过 15 分钟不可编辑");
        }
        if (content == null || content.isBlank()) {
            throw BizException.param("内容不能为空");
        }
        o.setContent(content);
        o.setRevision(o.getRevision() == null ? 1 : o.getRevision() + 1);
        opinionMapper.updateById(o);
        return view(o, UserContext.get());
    }

    public void delete(Long id) {
        ApprovalOpinion o = requireOpinion(id);
        boolean mine = o.getAuthorId().equals(UserContext.userId())
                && o.getCreatedAt() != null && o.getCreatedAt().plusMinutes(15).isAfter(LocalDateTime.now());
        if (!mine && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "仅作者 15 分钟内或管理员可删除");
        }
        o.setDeletedAt(LocalDateTime.now());
        opinionMapper.updateById(o);
    }

    public void markRead(Long id) {
        ApprovalOpinion o = requireOpinion(id);
        if (!canSee(o, UserContext.get())) {
            throw BizException.of(ErrorCode.OPINION_FORBIDDEN);
        }
        cache.set("op:read:" + UserContext.userId() + ":" + id, "1", Duration.ofDays(30));
    }

    public Map<String, Object> unreadCount(String bizType, Long bizId) {
        UserContext.UserInfo me = UserContext.get();
        List<ApprovalOpinion> all = opinionMapper.selectList(Wrappers.<ApprovalOpinion>lambdaQuery()
                .eq(bizType != null, ApprovalOpinion::getBizType, bizType)
                .eq(bizId != null, ApprovalOpinion::getBizId, bizId)
                .isNull(ApprovalOpinion::getDeletedAt));
        long unread = all.stream().filter(o -> canSee(o, me))
                .filter(o -> !cache.exists("op:read:" + me.userId() + ":" + o.getId()))
                .filter(o -> !o.getAuthorId().equals(me.userId()))
                .count();
        return D.map("unread", unread);
    }

    // ---------------- 模板 ----------------

    public List<Map<String, Object>> listTemplates(String scene, String category, Boolean enabled) {
        var q = Wrappers.<OpinionTemplate>lambdaQuery().orderByAsc(OpinionTemplate::getSortOrder);
        if (scene != null) {
            q.eq(OpinionTemplate::getScene, scene);
        }
        if (category != null) {
            q.eq(OpinionTemplate::getCategory, category);
        }
        if (enabled != null) {
            q.eq(OpinionTemplate::getEnabled, enabled);
        }
        return templateMapper.selectList(q).stream().map(this::templateView).toList();
    }

    public Map<String, Object> createTemplate(Map<String, Object> body) {
        OpinionTemplate t = new OpinionTemplate();
        t.setTenantId(UserContext.tenantId());
        t.setScene(str(body.getOrDefault("scene", "TRIP"), "TRIP"));
        t.setRoleScope(str(body.getOrDefault("roleScope", "APPROVER"), "APPROVER"));
        t.setCategory(str(body.getOrDefault("category", "OTHER"), "OTHER"));
        t.setTitle(str(body.getOrDefault("title", "未命名模板"), "未命名模板"));
        t.setContent(str(body.getOrDefault("content", ""), ""));
        t.setVariablesJson(Json.write(body.getOrDefault("variables", List.of())));
        t.setDefaultAction(str(body.getOrDefault("defaultAction", "COMMENT"), "COMMENT"));
        t.setDefaultVisibility(str(body.getOrDefault("defaultVisibility", "PUBLIC"), "PUBLIC"));
        t.setNotifyPolicy(str(body.getOrDefault("notifyPolicy", "AUTHOR"), "AUTHOR"));
        t.setEnabled(true);
        t.setSortOrder(0);
        t.setUsageCount(0);
        t.setRevision(1);
        templateMapper.insert(t);
        return templateView(t);
    }

    public Map<String, Object> updateTemplate(Long id, Map<String, Object> body) {
        OpinionTemplate t = requireTemplate(id);
        if (body.get("title") != null) {
            t.setTitle(String.valueOf(body.get("title")));
        }
        if (body.get("content") != null) {
            t.setContent(String.valueOf(body.get("content")));
        }
        if (body.get("enabled") != null) {
            t.setEnabled(Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        }
        if (body.get("defaultAction") != null) {
            t.setDefaultAction(String.valueOf(body.get("defaultAction")));
        }
        t.setRevision(t.getRevision() == null ? 1 : t.getRevision() + 1);
        templateMapper.updateById(t);
        return templateView(t);
    }

    public void deleteTemplate(Long id) {
        OpinionTemplate t = requireTemplate(id);
        t.setEnabled(false);
        templateMapper.updateById(t);
    }

    public Map<String, Object> previewTemplate(Long id, Map<String, Object> context) {
        OpinionTemplate t = requireTemplate(id);
        List<Map<String, Object>> vars = Json.read(t.getVariablesJson(), new TypeReference<>() {
        });
        List<String> missing = new ArrayList<>();
        if (vars != null) {
            for (Map<String, Object> v : vars) {
                if (Boolean.TRUE.equals(v.get("required"))) {
                    Object val = path(context, String.valueOf(v.get("path")));
                    if (val == null) {
                        missing.add(String.valueOf(v.get("key")));
                    }
                }
            }
        }
        if (!missing.isEmpty()) {
            throw BizException.of(ErrorCode.TEMPLATE_VAR_MISSING, "缺少模板变量：" + String.join(",", missing));
        }
        return D.map("content", render(id, context), "missingVariables", List.of());
    }

    /** 模板渲染：只做字符串替换，不执行表达式 */
    public String render(Long templateId, Map<String, Object> context) {
        OpinionTemplate t = requireTemplate(templateId);
        Matcher m = VAR.matcher(t.getContent());
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = path(context, m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : String.valueOf(v)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 审批页推荐：规则命中优先 → 角色 → 历史频次；LLM 不生成结论 */
    public Map<String, Object> suggestions(Long approvalId) {
        ApprovalItem item = itemMapper.selectById(approvalId);
        if (item == null) {
            throw BizException.param("审批单不存在");
        }
        String scene = "TRIP".equals(item.getBizType()) ? "TRIP" : "EXPENSE";
        List<OpinionTemplate> templates = templateMapper.selectList(Wrappers.<OpinionTemplate>lambdaQuery()
                .eq(OpinionTemplate::getScene, scene).eq(OpinionTemplate::getEnabled, true)
                .orderByDesc(OpinionTemplate::getUsageCount));
        Map<String, Object> ctx = Json.read(item.getSummaryJson(), new TypeReference<>() {
        });
        Map<String, Object> context = D.map("approval", D.map("approvalId", item.getId(), "bizNo", item.getBizNo()),
                "compliance", ctx == null ? Map.of() : ctx);

        List<Map<String, Object>> out = new ArrayList<>();
        for (OpinionTemplate t : templates) {
            double score = 0.3;
            String reason = "角色匹配";
            if ("COMPLIANCE".equals(t.getCategory()) && ctx != null && "OVER_LIMIT".equals(ctx.get("result"))) {
                score = 0.92;
                reason = "命中规则超标";
            } else if ("BUDGET".equals(t.getCategory())) {
                score = 0.5;
                reason = "预算类模板";
            }
            out.add(D.map("templateId", t.getId(), "title", t.getTitle(), "action", t.getDefaultAction(),
                    "visibility", t.getDefaultVisibility(), "content", safeRender(t, context),
                    "score", score, "reason", reason));
        }
        out.sort(Comparator.comparingDouble(m -> -((Number) m.get("score")).doubleValue()));
        return D.map("suggestions", out, "degraded", false);
    }

    private String safeRender(OpinionTemplate t, Map<String, Object> ctx) {
        Matcher m = VAR.matcher(t.getContent());
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = path(ctx, m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : String.valueOf(v)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private Object path(Map<String, Object> ctx, String path) {
        if (ctx == null || path == null) {
            return null;
        }
        Object cur = ctx;
        for (String part : path.split("\\.")) {
            String key = part;
            Integer idx = null;
            int lb = part.indexOf('[');
            if (lb > 0 && part.endsWith("]")) {
                key = part.substring(0, lb);
                idx = Integer.parseInt(part.substring(lb + 1, part.length() - 1));
            }
            if (cur instanceof Map<?, ?> m) {
                cur = m.get(key);
            } else {
                return null;
            }
            if (idx != null) {
                if (cur instanceof List<?> l && l.size() > idx) {
                    cur = l.get(idx);
                } else {
                    return null;
                }
            }
        }
        return cur;
    }

    // ---------------- 可见性 ----------------

    public boolean canSee(ApprovalOpinion o, UserContext.UserInfo me) {
        if (o.getAuthorId() != null && o.getAuthorId().equals(me.userId())) {
            return true;
        }
        if (me.isAdmin()) {
            return true;
        }
        return switch (o.getVisibility() == null ? "PUBLIC" : o.getVisibility()) {
            case "PUBLIC" -> true;
            case "APPROVER_ONLY" -> me.isApprover() || me.isFinance();
            case "FINANCE_ONLY" -> me.isFinance();
            default -> false;
        };
    }

    public Map<String, Object> view(ApprovalOpinion o, UserContext.UserInfo me) {
        List<Object> attachments = o.getAttachmentsJson() == null ? List.of()
                : Json.read(o.getAttachmentsJson(), new TypeReference<>() {
        });
        List<Object> mentions = o.getMentionsJson() == null ? List.of()
                : Json.read(o.getMentionsJson(), new TypeReference<>() {
        });
        return D.map("opinionId", o.getId(), "bizType", o.getBizType(), "bizId", o.getBizId(),
                "node", o.getNode(), "authorId", o.getAuthorId(), "authorName", o.getAuthorName(),
                "authorRole", o.getAuthorRole(), "action", o.getAction(), "content", o.getContent(),
                "visibility", o.getVisibility(), "parentId", o.getParentId(), "rootId", o.getRootId(),
                "depth", o.getDepth(), "attachments", attachments, "mentions", mentions,
                "templateId", o.getTemplateId(),
                "readByMe", cache.exists("op:read:" + me.userId() + ":" + o.getId())
                        || (o.getAuthorId() != null && o.getAuthorId().equals(me.userId())),
                "parentDeleted", o.getParentId() != null && isDeleted(o.getParentId()),
                "revision", o.getRevision(),
                "createdAt", o.getCreatedAt() == null ? null : o.getCreatedAt().toString(),
                "updatedAt", o.getUpdatedAt() == null ? null : o.getUpdatedAt().toString());
    }

    private boolean isDeleted(Long id) {
        ApprovalOpinion p = opinionMapper.selectById(id);
        return p == null || p.getDeletedAt() != null;
    }

    private ApprovalOpinion requireOpinion(Long id) {
        ApprovalOpinion o = opinionMapper.selectById(id);
        if (o == null || o.getDeletedAt() != null) {
            throw BizException.of(ErrorCode.OPINION_NOT_FOUND);
        }
        return o;
    }

    private OpinionTemplate requireTemplate(Long id) {
        OpinionTemplate t = templateMapper.selectById(id);
        if (t == null) {
            throw BizException.param("模板不存在");
        }
        return t;
    }

    private Map<String, Object> templateView(OpinionTemplate t) {
        return D.map("templateId", t.getId(), "scene", t.getScene(), "roleScope", t.getRoleScope(),
                "category", t.getCategory(), "title", t.getTitle(), "content", t.getContent(),
                "variables", Json.read(t.getVariablesJson(), new TypeReference<>() {
                }),
                "defaultAction", t.getDefaultAction(), "defaultVisibility", t.getDefaultVisibility(),
                "notifyPolicy", t.getNotifyPolicy(), "enabled", t.getEnabled(),
                "revision", t.getRevision(), "usageCount", t.getUsageCount());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Object o) {
        return (Map<String, Object>) o;
    }

    private String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }
}