$ErrorActionPreference = 'Continue'
$base = "http://127.0.0.1:8080"
$script:pass = 0; $script:fail = 0
$script:respFile = Join-Path $env:TEMP "tea-resp.json"
$script:bodyFile = Join-Path $env:TEMP "tea-body.json"

function Call($method, $path, $token, $obj) {
  Remove-Item $script:respFile -ErrorAction SilentlyContinue
  $a = @('-s', '-o', $script:respFile, '-w', '%{http_code}', '-X', $method, "$base$path", '--max-time', '150')
  if ($token) { $a += @('-H', "Authorization: Bearer $token") }
  if ($null -ne $obj) {
    [IO.File]::WriteAllText($script:bodyFile, ($obj | ConvertTo-Json -Depth 12 -Compress), (New-Object Text.UTF8Encoding($false)))
    $a += @('-H', 'Content-Type: application/json; charset=utf-8', '--data-binary', "@$($script:bodyFile)")
  }
  $code = (& curl.exe @a)
  $raw = ''
  if (Test-Path $script:respFile) { $raw = [IO.File]::ReadAllText($script:respFile, [Text.Encoding]::UTF8) }
  if ($raw.Trim().StartsWith('{') -or $raw.Trim().StartsWith('[')) {
    try { return ($raw | ConvertFrom-Json) } catch { }
  }
  return [pscustomobject]@{ code = -1; message = "HTTP $code $raw" }
}
function Get-In($obj, [string]$path, $default = 'n/a') {
  try {
    $cur = $obj
    foreach ($p in $path.Split('.')) {
      if ($null -eq $cur) { return $default }
      if ($cur -is [System.Collections.IList] -and $p -match '^\d+$') { $cur = $cur[[int]$p] }
      else { $cur = $cur.$p }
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
  $r = Call POST "/api/v1/auth/login" $null @{ phone = $phone; code = "123456" }
  if ($null -eq $r.data) { Write-Host ("  LOGIN-ERR {0}: {1}" -f $phone, $r.message); return $null }
  return $r.data.accessToken
}

Write-Host "===== A. 认证 ====="
$emp = Login "13800000004"
$appr = Login "13800000003"
$fin = Login "13800000002"
$admin = Login "13800000001"
Check "login-employee" ($null -ne $emp) ("tokenLen=" + $(if ($emp) { $emp.Length } else { 0 }))
Check "login-approver" ($null -ne $appr) ""
Check "login-finance" ($null -ne $fin) ""
$me = Call GET "/api/v1/auth/me" $emp $null
Check "auth/me" ($me.code -eq 0 -and (Get-In $me 'data.role') -eq "EMPLOYEE") ("role=" + (Get-In $me 'data.role'))
Check "auth-required-401" ((Call GET "/api/v1/auth/me" $null $null).code -eq 10001) ""

Write-Host "===== B. 城市字典 ====="
$a = Call GET "/api/v1/common/airports?keyword=%E4%B8%8A%E6%B5%B7" $emp $null
Check "airports-search" ($a.code -eq 0 -and (Get-In $a 'data.total' 0) -gt 0) ("count=" + (Get-In $a 'data.total'))
$cl = Call GET "/api/v1/common/city-level?city=%E4%B8%8A%E6%B5%B7" $emp $null
Check "city-level" ((Get-In $cl 'data.cityLevel') -eq "TIER_1") ("level=" + (Get-In $cl 'data.cityLevel') + " iata=" + (Get-In $cl 'data.iata'))

Write-Host "===== C. 制度判定 ====="
$chk = Call POST "/api/v1/policies/check" $emp @{ employeeId = 1004; tripType = "DOMESTIC"; cityLevel = "TIER_1"; items = @(@{ category = "HOTEL"; amount = "800.00"; currency = "CNY"; date = "2026-11-24" }) }
Check "policy-check-overlimit" ($chk.code -eq 0 -and (Get-In $chk 'data.result') -eq "OVER_LIMIT") ("result=" + (Get-In $chk 'data.result') + " excess=" + (Get-In $chk 'data.violations.0.excess') + " citations=" + (Get-In $chk 'data.citations.Count' 0))
$chk2 = Call POST "/api/v1/policies/check" $emp @{ employeeId = 1004; tripType = "DOMESTIC"; cityLevel = "TIER_1"; items = @(@{ category = "HOTEL"; amount = "580.00"; currency = "CNY" }) }
Check "policy-check-pass" ((Get-In $chk2 'data.result') -eq "PASS") ("result=" + (Get-In $chk2 'data.result'))
$exp = Call POST "/api/v1/policies/explain" $emp @{ question = "上海住宿标准是多少"; context = @{ cityLevel = "TIER_1" } }
Check "policy-explain" ($exp.code -eq 0 -and (Get-In $exp 'data.answer') -ne 'n/a') ("degraded=" + (Get-In $exp 'data.degraded') + " citations=" + (Get-In $exp 'data.citations.Count' 0))

Write-Host "===== D. 行程卡片 / 确认 / 提交 ====="
$card = Call GET "/api/v1/employee/trips/5001/plan-card" $emp $null
Check "plan-card" ($card.code -eq 0) ("result=" + (Get-In $card 'data.compliance.result') + " version=" + (Get-In $card 'data.planCardVersion') + " segments=" + (Get-In $card 'data.segments.Count' 0))
$ver = [int](Get-In $card 'data.planCardVersion' 1)
$cf = Call POST "/api/v1/employee/trips/5001/plan-card/confirm" $emp @{ planCardVersion = $ver; accepted = $true; acceptedOverLimit = $true; overLimitReason = "客户指定酒店，超出部分个人承担" }
Check "plan-card-confirm" ($cf.code -eq 0) ("status=" + (Get-In $cf 'data.status') + " msg=" + (Get-In $cf 'message'))
$sub = Call POST "/api/v1/employee/trips/5001/submit" $emp @{}
$approvalId = Get-In $sub 'data.approvalId' $null
Check "trip-submit" ($sub.code -eq 0 -and $null -ne $approvalId) ("approvalId=" + $approvalId + " status=" + (Get-In $sub 'data.status') + " auto=" + (Get-In $sub 'data.autoApproved'))

Write-Host "===== E. 审批摘要 / 意见 / 动作 ====="
$pending = Call GET "/api/v1/employee/approvals" $appr $null
Check "approvals-pending" ($pending.code -eq 0) ("count=" + (Get-In $pending 'data.total' 0))
if ($null -eq $approvalId) { $approvalId = Get-In $pending 'data.list.0.approvalId' $null }
$sm = Call GET "/api/v1/employee/approvals/$approvalId/summary" $appr $null
Check "approval-summary" ($sm.code -eq 0) ("total=" + (Get-In $sm 'data.amount.total') + " risks=" + (Get-In $sm 'data.riskHints.Count' 0) + " msg=" + (Get-In $sm 'message'))
$sug = Call GET "/api/v1/employee/approvals/$approvalId/opinion-suggestions" $appr $null
Check "opinion-suggestions" ($sug.code -eq 0 -and (Get-In $sug 'data.suggestions.Count' 0) -gt 0) ("count=" + (Get-In $sug 'data.suggestions.Count' 0))

$op = Call POST "/api/v1/opinions" $fin @{ bizType = "TRIP"; bizId = 5001; content = "财务内部：这单酒店协议价可再谈 5%"; visibility = "FINANCE_ONLY" }
Check "opinion-create-finance-only" ($op.code -eq 0) ("opinionId=" + (Get-In $op 'data.opinionId'))
$listEmp = Call GET "/api/v1/opinions?bizType=TRIP&bizId=5001" $emp $null
$empLeak = @($listEmp.data | Where-Object { $_.visibility -eq "FINANCE_ONLY" }).Count
Check "opinion-visibility-filter" ($empLeak -eq 0) ("employee sees finance-only=" + $empLeak)
$listFin = Call GET "/api/v1/opinions?bizType=TRIP&bizId=5001" $fin $null
Check "opinion-finance-visible" ((@($listFin.data | Where-Object { $_.visibility -eq "FINANCE_ONLY" })).Count -ge 1) ""

$act = Call POST "/api/v1/approvals/$approvalId/actions" $appr @{ action = "APPROVE"; opinion = @{ content = "同意，注意控制酒店成本"; visibility = "PUBLIC" }; expectedVersion = 0 }
Check "approval-action-approve" ($act.code -eq 0) ("itemStatus=" + (Get-In $act 'data.itemStatus') + " bizStatus=" + (Get-In $act 'data.bizStatus') + " next=" + (Get-In $act 'data.nextNode') + " opinions=" + (Get-In $act 'data.opinions.Count' 0))

Write-Host "===== F. 草稿双模 ====="
$d = Call POST "/api/v1/employee/drafts" $emp @{ scene = "TRIP_APPLY"; mode = "CHAT" }
$draftId = Get-In $d 'data.draftId' $null
Check "draft-create" ($d.code -eq 0 -and $null -ne $draftId) ("draftId=" + $draftId)
$ex = Call POST "/api/v1/employee/drafts/$draftId/extract" $emp @{ text = "下周去上海出差三天，预算 3000"; mergeStrategy = "FILL_ONLY" }
$dest = $ex.data.slots.'trip.destination'.value
Check "draft-extract" ($ex.code -eq 0 -and $dest -eq "上海") ("dest=" + $dest + " missing=" + ((Get-In $ex 'data.missingKeys' @()) -join ",") + " needConfirm=" + ((Get-In $ex 'data.needConfirmKeys' @()) -join ","))
$undo = Call POST "/api/v1/employee/drafts/$draftId/extract" $emp @{ text = "改成北京出发"; mergeStrategy = "FILL_ONLY" }
Check "draft-extract-2" ($undo.code -eq 0) ("missing=" + ((Get-In $undo 'data.missingKeys' @()) -join ","))

Write-Host ""
Write-Host ("RESULT: PASS={0} FAIL={1}" -f $script:pass, $script:fail)