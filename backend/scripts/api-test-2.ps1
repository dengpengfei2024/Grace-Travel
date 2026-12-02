$ErrorActionPreference = 'Continue'
$base = "http://127.0.0.1:8080"
$script:pass = 0; $script:fail = 0
$script:respFile = Join-Path $env:TEMP "tea-resp2.json"
$script:bodyFile = Join-Path $env:TEMP "tea-body2.json"

function Call($method, $path, $token, $obj, $headers = @{}) {
  Remove-Item $script:respFile -ErrorAction SilentlyContinue
  $a = @('-s', '-o', $script:respFile, '-w', '%{http_code}', '-X', $method, "$base$path", '--max-time', '150')
  if ($token) { $a += @('-H', "Authorization: Bearer $token") }
  foreach ($k in $headers.Keys) { $a += @('-H', "$k`:$($headers[$k])") }
  if ($null -ne $obj) {
    [IO.File]::WriteAllText($script:bodyFile, ($obj | ConvertTo-Json -Depth 12 -Compress), (New-Object Text.UTF8Encoding($false)))
    $a += @('-H', 'Content-Type: application/json; charset=utf-8', '--data-binary', "@$($script:bodyFile)")
  }
  $code = (& curl.exe @a)
  $raw = ''
  if (Test-Path $script:respFile) { $raw = [IO.File]::ReadAllText($script:respFile, [Text.Encoding]::UTF8) }
  if ($raw.Trim().StartsWith('{') -or $raw.Trim().StartsWith('[')) { try { return ($raw | ConvertFrom-Json) } catch { } }
  return [pscustomobject]@{ code = -1; message = "HTTP $code $raw" }
}
function Get-In($obj, [string]$path, $default = 'n/a') {
  try {
    $cur = $obj
    foreach ($p in $path.Split('.')) {
      if ($null -eq $cur) { return $default }
      if ($cur -is [System.Collections.IList] -and $p -match '^\d+$') { $cur = $cur[[int]$p] } else { $cur = $cur.$p }
    }
    if ($null -eq $cur) { return $default }
    return $cur
  } catch { return $default }
}
function Check($name, $cond, $detail) {
  if ($cond) { $script:pass++; Write-Host ("PASS  {0}  {1}" -f $name, $detail) }
  else { $script:fail++; Write-Host ("FAIL  {0}  {1}" -f $name, $detail) }
}
function Login($phone) {
  for ($i = 0; $i -lt 15; $i++) {
    $r0 = Call POST "/api/v1/auth/sms-code" $null @{ phone = $phone }
    if ($r0.code -eq 0) { break }
    Start-Sleep -Seconds 5
  }
  return (Call POST "/api/v1/auth/login" $null @{ phone = $phone; code = "123456" }).data.accessToken
}

$emp = Login "13800000004"
$appr = Login "13800000003"
$admin = Login "13800000001"
$fin = Login "13800000002"

Write-Host "===== G. 搜索 / 比价 / 二次校验 ====="
$s = Call POST "/api/v1/search/flights" $emp @{ from = "PEK"; to = "HKG"; date = "2026-12-01" }
$searchId = Get-In $s 'data.searchId'
Check "search-created" ($s.code -eq 0 -and $null -ne $searchId) ("searchId=" + $searchId + " status=" + (Get-In $s 'data.status'))
$sr = $null
for ($i = 0; $i -lt 25; $i++) {
  $sr = Call GET "/api/v1/search/$searchId" $emp $null
  if ((Get-In $sr 'data.status') -eq "DONE") { break }
  Start-Sleep -Seconds 1
}
$suppliers = (Get-In $sr 'data.suppliers' @())
$supCodes = ($suppliers | ForEach-Object { $_.code + "=" + $_.status }) -join ","
$duffelOk = @($suppliers | Where-Object { $_.code -eq "SUP_DUFFEL" -and $_.status -eq "OK" }).Count
Check "search-done" ((Get-In $sr 'data.status') -eq "DONE") ("suppliers=" + $supCodes)
Check "search-duffel-real" ($duffelOk -ge 1) ("duffelOk=" + $duffelOk)

$options = (Get-In $sr 'data.options' @())
$duffelOpt = @($options | Where-Object { $_.source -eq "DUFFEL" }) | Select-Object -First 1
Check "search-duffel-options" ($null -ne $duffelOpt) ("options=" + $options.Count + " duffelPrice=" + (Get-In $duffelOpt 'comparablePrice') + " price=" + (Get-In $duffelOpt 'price') + " orig=" + (Get-In $duffelOpt 'originalAmount') + (Get-In $duffelOpt 'originalCurrency'))

$cmp = Call POST "/api/v1/search/$searchId/compare" $emp @{ limitAmount = "2000.00"; sortBy = "PRICE" }
Check "compare" ($cmp.code -eq 0) ("normalized=" + (Get-In $cmp 'data.normalized.Count' 0) + " bestByPrice=" + (Get-In $cmp 'data.bestByPrice') + " incomparable=" + (Get-In $cmp 'data.incomparable.Count' 0))

$quoteId = if ($null -ne $duffelOpt) { $duffelOpt.quoteId } else { Get-In $cmp 'data.normalized.0.quoteId' }
$q = Call GET "/api/v1/quotes/$quoteId" $emp $null
Check "quote-snapshot" ($q.code -eq 0) ("price=" + (Get-In $q 'data.price') + " expiresAt=" + (Get-In $q 'data.expiresAt'))
$v = Call POST "/api/v1/quotes/$quoteId/verify" $emp $null @{ 'Idempotency-Key' = "verify-$quoteId" }
Check "quote-verify" ($v.code -eq 0) ("valid=" + (Get-In $v 'data.valid') + " priceChanged=" + (Get-In $v 'data.priceChanged'))
$v2 = Call POST "/api/v1/quotes/$quoteId/verify" $emp $null @{ 'Idempotency-Key' = "verify-$quoteId" }
Check "quote-verify-replay" ($v2.code -eq 0) ""

Write-Host "===== H. 下单 / 支付 / 回调 / 出票 ====="
$bkBody = @{ quoteId = $quoteId; tripId = 5002; passengers = @(@{ name = "张三"; idNo = "E12345678"; bornOn = "1990-01-01" }); contact = @{ name = "张三"; phone = "13800000004" } }
$bk = Call POST "/api/v1/bookings" $emp $bkBody @{ 'Idempotency-Key' = "bk-test-1" }
Check "booking-create" ($bk.code -eq 0) ("orderNo=" + (Get-In $bk 'data.orderNo') + " status=" + (Get-In $bk 'data.status') + " amount=" + (Get-In $bk 'data.amount') + " msg=" + (Get-In $bk 'message'))
$bk2 = Call POST "/api/v1/bookings" $emp $bkBody @{ 'Idempotency-Key' = "bk-test-1" }
Check "booking-idempotent" ((Get-In $bk2 'data.orderNo') -eq (Get-In $bk 'data.orderNo')) ("replay=" + (Get-In $bk2 'data.idempotentReplay'))
$bookingId = Get-In $bk 'data.bookingId'
$pay = Call POST "/api/v1/bookings/$bookingId/pay" $emp @{ channel = "ALIPAY" }
$tradeNo = Get-In $pay 'data.tradeNo'
$orderNo = Get-In $bk 'data.orderNo'
$amount = Get-In $bk 'data.amount'
Check "booking-pay" ($pay.code -eq 0 -and $null -ne $tradeNo) ("tradeNo=" + $tradeNo + " status=" + (Get-In $pay 'data.status'))
$sign = Call GET "/api/v1/open/pay/mock-sign?orderNo=$orderNo&tradeNo=$tradeNo&amount=$amount" $null $null
$signVal = Get-In $sign 'data.sign'
Check "mock-sign" ($null -ne $signVal -and $signVal -ne 'n/a') ("signLen=" + ($signVal.Length))
$cb = Call POST "/api/v1/open/pay/callback" $null @{ orderNo = $orderNo; tradeNo = $tradeNo; amount = $amount; sign = $signVal }
Check "pay-callback" ($cb.code -eq 0) ("status=" + (Get-In $cb 'data.status') + " replay=" + (Get-In $cb 'data.idempotentReplay'))
$bt = Call GET "/api/v1/bookings/$bookingId/timeline" $emp $null
$timeline = (Get-In $bt 'data.events' @())
$hasTicketed = @($timeline | Where-Object { $_.type -eq "TICKETED" }).Count
Check "booking-ticketed" ($hasTicketed -ge 1) ("events=" + (($timeline | ForEach-Object { $_.type }) -join ">"))

Write-Host "===== I. 报销 ====="
$qr = Call POST "/api/v1/employee/trips/5001/quick-reimburse" $emp @{ dryRun = $true }
Check "quick-reimburse" ($qr.code -eq 0) ("total=" + (Get-In $qr 'data.totalAmount') + " missing=" + (Get-In $qr 'data.missingInvoices.Count' 0) + " canSubmit=" + (Get-In $qr 'data.canSubmit'))
$rep = Call POST "/api/v1/expenses/reports" $emp @{ tripId = 5001; autoCollect = $true }
$reportId = Get-In $rep 'data.reportId'
$reportNo = Get-In $rep 'data.reportNo'
Check "expense-create" ($rep.code -eq 0) ("reportId=" + $reportId + " total=" + (Get-In $rep 'data.totalAmount') + " items=" + (Get-In $rep 'data.items.Count' 0))
$add = Call POST "/api/v1/expenses/reports/$reportId/items" $emp @{ category = "MEAL"; amount = "380.00"; date = "2026-11-25" }
Check "expense-add-item" ($add.code -eq 0) ("itemId=" + (Get-In $add 'data.itemId'))
$subExp = Call POST "/api/v1/expenses/reports/$reportId/submit" $emp $null
Check "expense-submit-need-reason" ($subExp.code -eq 30002 -or $subExp.code -eq 0) ("code=" + $subExp.code + " msg=" + (Get-In $subExp 'message'))
if ($subExp.code -ne 0) {
  Call PUT "/api/v1/expenses/reports/$reportId" $emp @{ overLimitReason = "餐补超标因客户临时会议，已获部门口头同意" } | Out-Null
  $subExp = Call POST "/api/v1/expenses/reports/$reportId/submit" $emp $null
}
Check "expense-submit" ($subExp.code -eq 0) ("status=" + (Get-In $subExp 'data.status') + " approvalId=" + (Get-In $subExp 'data.approvalId'))
$expApproval = Get-In $subExp 'data.approvalId'
$ap = Call POST "/api/v1/employee/approvals/$expApproval/approve" $appr @{ remark = "同意" }
Check "expense-approve" ($ap.code -eq 0) ("itemStatus=" + (Get-In $ap 'data.itemStatus') + " bizStatus=" + (Get-In $ap 'data.bizStatus'))
if ((Get-In $ap 'data.bizStatus') -ne "APPROVED") {
  $pend = Call GET "/api/v1/employee/approvals" $fin $null
  $fid = Get-In $pend 'data.list.0.approvalId' 'n/a'
  if ($fid -ne 'n/a') {
    $ap2 = Call POST "/api/v1/employee/approvals/$fid/approve" $fin @{ remark = "财务复核通过" }
    Check "expense-approve-finance" ($ap2.code -eq 0) ("bizStatus=" + (Get-In $ap2 'data.bizStatus'))
  }
}

Write-Host "===== J. 发票 ====="
function UploadInvoice($invCode, $invNo, $amt) {
$img = Join-Path $PSScriptRoot "..\samples\invoice-sample.png"   # 放一张样例发票图片到 backend/samples/
  $out = Join-Path $env:TEMP "tea-inv.json"
  $a = @('-s', '-o', $out, '-w', '%{http_code}', '-X', 'POST', "$base/api/v1/invoices/upload",
    '-H', "Authorization: Bearer $emp", '-F', "file=@$img;type=image/png",
    '-F', "invoiceCode=$invCode", '-F', "invoiceNo=$invNo", '-F', "amount=$amt", '-F', 'taxAmount=72.45', '--max-time', '150')
  $null = (& curl.exe @a)
  return ([IO.File]::ReadAllText($out, [Text.Encoding]::UTF8) | ConvertFrom-Json)
}
$inv = UploadInvoice '033001900999' '99990001' '1280.00'
$invoiceId = Get-In $inv 'data.invoiceId'
Check "invoice-upload" ($inv.code -eq 0) ("invoiceId=" + $invoiceId + " verifyStatus=" + (Get-In $inv 'data.verifyStatus') + " ocrUsed=" + (Get-In $inv 'data.ocrUsed'))
$ver = Call POST "/api/v1/invoices/verify" $emp @{ invoiceIds = @([long]$invoiceId) }
Check "invoice-verify" ((Get-In $ver 'data.results.0.status') -eq "VALID") ("status=" + (Get-In $ver 'data.results.0.status'))
$dup = UploadInvoice '033001900111' '01234567' '1280.00'
Check "invoice-duplicate-30009" ($dup.code -eq 30009) ("code=" + $dup.code + " msg=" + (Get-In $dup 'message'))

Write-Host "===== K. 运维 / 对账 / 供应商自检 ====="
$prov = Call GET "/api/v1/ops/providers" $admin $null
Check "ops-providers" ($prov.code -eq 0) ("mode=" + (Get-In $prov 'data.dataMode') + " duffelConfigured=" + (Get-In $prov 'data.duffel.configured') + " token=" + (Get-In $prov 'data.duffel.tokenPrefix'))
$probe = Call POST "/api/v1/ops/providers/duffel/probe?from=PEK&to=HKG" $admin $null
Check "ops-duffel-probe" ((Get-In $probe 'data.ok') -eq $true) ("offers=" + (Get-In $probe 'data.offers') + " currency=" + (Get-In $probe 'data.currency') + " reason=" + (Get-In $probe 'data.reason'))
$rec = Call GET "/api/v1/ops/reconciliation?reportNo=$reportNo" $admin $null
Check "ops-reconciliation" ($rec.code -eq 0) ("balanced=" + (Get-In $rec 'data.balanced') + " diffs=" + (Get-In $rec 'data.diffs.Count' 0) + " reportTotal=" + (Get-In $rec 'data.reportTotal'))
$met = Call GET "/api/v1/ops/metrics" $admin $null
Check "ops-metrics" ($met.code -eq 0) ("runs=" + (Get-In $met 'data.agentRuns') + " aiEnabled=" + (Get-In $met 'data.aiEnabled'))

Write-Host "===== L. Agent 会话 / SSE / 恢复 ====="
$sess = Call POST "/api/v1/agent/sessions" $emp @{ scene = "POLICY_QA" }
$sid = Get-In $sess 'data.sessionId'
Check "chat-session" ($sess.code -eq 0 -and $null -ne $sid) ("sessionId=" + $sid)
$msg = Call POST "/api/v1/agent/sessions/$sid/messages" $emp @{ content = "上海住宿标准是多少"; clientMsgId = "m-1" }
Check "chat-message" ($msg.code -eq 0) ("runId=" + (Get-In $msg 'data.runId') + " status=" + (Get-In $msg 'data.status') + " msg=" + (Get-In $msg 'message'))
$mlist = Call GET "/api/v1/agent/sessions/$sid/messages" $emp $null
Check "chat-messages" ((Get-In $mlist 'data.total' 0) -ge 2) ("total=" + (Get-In $mlist 'data.total'))
$sse = (& curl.exe -s -N --max-time 15 -H "Authorization: Bearer $emp" "$base/api/v1/agent/sessions/$sid/stream")
$sseText = ($sse -join "`n")
Check "chat-sse" ($sseText -match "event:(token|done|plan_update)") ("len=" + $sseText.Length)
$resume = Call POST "/api/v1/agent/sessions/$sid/resume" $emp $null
Check "chat-resume" ($resume.code -eq 0) ("snapshotVersion=" + (Get-In $resume 'data.snapshotVersion'))

Write-Host ""
Write-Host ("RESULT: PASS={0} FAIL={1}" -f $script:pass, $script:fail)