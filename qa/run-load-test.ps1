# Runs the JMeter load test through Maven, then checks and summarises the result.
# Start the app first. The admin password is read from .env.
param([int]$Port = 8080, [int]$Threads = 20, [int]$Loops = 100)

$root = Resolve-Path "$PSScriptRoot\.."
$values = Get-Content "$root\.env" -Raw | ConvertFrom-StringData
$env:LOAD_TEST_PASSWORD = $values.DEMO_ADMIN_PASSWORD
Push-Location $root
try {
    .\mvnw.cmd -B -q -Pload-test "jmeter:configure@configuration" jmeter:jmeter "-Dload.port=$Port" "-Dload.threads=$Threads" "-Dload.loops=$Loops"
    if ($LASTEXITCODE -ne 0) { exit 1 }
} finally {
    Pop-Location
    Remove-Item Env:LOAD_TEST_PASSWORD
}

$file = Get-ChildItem "$root\target\jmeter\results\*.csv" | Sort-Object LastWriteTime | Select-Object -Last 1
$rows = @(Import-Csv $file.FullName | Where-Object label -eq "GET /api/test")
if ($rows.Count -eq 0) { Write-Host "FAIL: no requests were sent (did the login work?)"; exit 1 }

$allowed = @($rows | Where-Object responseCode -eq "200").Count
$limited = @($rows | Where-Object responseCode -eq "429").Count
$other = $rows.Count - $allowed - $limited
$start = ($rows | ForEach-Object { [long]$_.timeStamp } | Measure-Object -Minimum).Minimum
$end = ($rows | ForEach-Object { [long]$_.timeStamp + [long]$_.elapsed } | Measure-Object -Maximum).Maximum
$seconds = ($end - $start) / 1000
$times = @($rows | ForEach-Object { [int]$_.elapsed } | Sort-Object)
$p95 = $times[[math]::Ceiling($times.Count * 0.95) - 1]
# ADMIN default: a full bucket of 50, plus 50 tokens per 60 seconds while the test runs.
$most = 50 + [math]::Floor($seconds * 50 / 60)

Write-Host ("Requests {0} from {1} threads in {2:n1} s = {3:n0} per second" -f $rows.Count, $Threads, $seconds, ($rows.Count / $seconds))
Write-Host "Allowed (200): $allowed, at most $most expected.  Limited (429): $limited.  Other: $other"
Write-Host ("Response time: median {0} ms, 95th percentile {1} ms" -f $times[[math]::Floor($times.Count / 2)], $p95)
if ($allowed -gt $most -or $other -gt 0) { Write-Host "FAIL"; exit 1 }
Write-Host "PASS"
