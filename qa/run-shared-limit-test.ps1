# Shows that all gateway instances share one limit, and that limited requests
# never reach the backend service.
# Start the system first with: docker compose up -d --build
param([string]$BaseUrl = "http://localhost:8090", [int]$Requests = 45, [int]$Instances = 3)

# The same tools have different names on Windows and Linux.
$onWindows = $env:OS -eq "Windows_NT"
$curl = if ($onWindows) { "curl.exe" } else { "curl" }
$nowhere = if ($onWindows) { "NUL" } else { "/dev/null" }

$values = Get-Content "$PSScriptRoot/../.env" -Raw | ConvertFrom-StringData
$body = @{ username = "demo-user"; password = $values.DEMO_USER_PASSWORD } | ConvertTo-Json
$token = (Invoke-RestMethod -Method Post "$BaseUrl/auth/login" -ContentType application/json -Body $body).token
$auth = "Authorization: Bearer $token"
$before = (Invoke-RestMethod "$BaseUrl/api/status" -Headers @{ Authorization = "Bearer $token" }).remaining

function Get-BackendCount {
    @(docker compose -f "$PSScriptRoot/../docker-compose.yml" logs products | Select-String "RECEIVED .* user=demo-user").Count
}
$backendBefore = Get-BackendCount

$timer = [Diagnostics.Stopwatch]::StartNew()
# One curl process sends all the requests together, so few tokens refill during the test.
$lines = & $curl -s -Z --parallel-max $Requests -o $nowhere -H $auth `
    -w "%{http_code} %header{x-served-by}\n" "$BaseUrl/api/products?request=[1-$Requests]"
$results = $lines | ForEach-Object {
    $code, $instance = $_ -split " ", 2
    [pscustomobject]@{ Code = $code; Instance = $instance }
}
$seconds = $timer.Elapsed.TotalSeconds

$results | Group-Object Instance | ForEach-Object {
    [pscustomobject]@{
        Instance = $_.Name
        Requests = $_.Count
        Allowed  = @($_.Group | Where-Object Code -eq "200").Count
        Limited  = @($_.Group | Where-Object Code -eq "429").Count
    }
} | Format-Table -AutoSize | Out-String | Write-Host

$reachedBackend = (Get-BackendCount) - $backendBefore
$allowed = @($results | Where-Object Code -eq "200").Count
$other = @($results | Where-Object { $_.Code -notin "200", "429" }).Count
$seen = @($results | Select-Object -ExpandProperty Instance -Unique).Count
# USER default: one token comes back every 6 seconds. The extra 1 covers a part-earned token.
$most = $before + [math]::Floor($seconds / 6) + 1

Write-Host ("Tokens at the start: {0}. Test took {1:n1} s." -f $before, $seconds)
Write-Host "Allowed in total: $allowed (expected $before to $most). Instances that answered: $seen. Other codes: $other"
Write-Host "Requests the backend received: $reachedBackend (must equal the allowed ones)"
if ($allowed -lt $before -or $allowed -gt $most -or $reachedBackend -ne $allowed -or $seen -ne $Instances -or $other -gt 0 -or @($results).Count -ne $Requests) { Write-Host "FAIL"; exit 1 }
Write-Host "PASS"
