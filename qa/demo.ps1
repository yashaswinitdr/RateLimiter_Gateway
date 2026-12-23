# A guided tour of the gateway. Start the system first: docker compose up -d --wait
param([string]$BaseUrl = "http://localhost:8090")

$values = Get-Content "$PSScriptRoot/../.env" -Raw | ConvertFrom-StringData

function Show-Step($text) { Write-Host "`n$text" -ForegroundColor Cyan }

function Get-Token($user, $password) {
    $body = @{ username = $user; password = $password } | ConvertTo-Json
    (Invoke-RestMethod -Method Post "$BaseUrl/auth/login" -ContentType application/json -Body $body).token
}

# Prints the status code, the tokens left and the gateway instance that answered.
function Send-Request($token, $label) {
    $info = curl.exe -s -o NUL -H "Authorization: Bearer $token" "$BaseUrl/api/products" `
        -w "%{http_code}|%header{x-ratelimit-remaining}|%header{x-served-by}"
    $code, $left, $instance = $info -split "\|"
    $color = if ($code -eq "200") { "Green" } else { "Red" }
    $word = if ($code -eq "200") { "allowed" } else { "blocked" }
    Write-Host ("   {0}  {1} {2}   tokens left: {3,-3} answered by {4}" -f $label, $code, $word, $left, $instance) -ForegroundColor $color
}

Show-Step "1. Ask for products without logging in"
Write-Host "   Status:" (curl.exe -s -o NUL -w "%{http_code}" "$BaseUrl/api/products") "(401 means: who are you?)"

Show-Step "2. Log in with a wrong password"
try { Get-Token "demo-user" "wrong" | Out-Null; Write-Host "   Logged in, which should not happen" }
catch { Write-Host "   Status:" ([int]$_.Exception.Response.StatusCode) "(no token given)" }

Show-Step "3. Log in correctly and look inside the token"
$user = Get-Token "demo-user" $values.DEMO_USER_PASSWORD
$payload = $user.Split(".")[1].Replace("-", "+").Replace("_", "/")
$payload += "=" * ((4 - $payload.Length % 4) % 4)
Write-Host "  " ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($payload)))

Show-Step "4. Ask for products with the token. The gateway fetches them from the product service"
curl.exe -s -H "Authorization: Bearer $user" "$BaseUrl/api/products" | ForEach-Object { Write-Host "  " $_ }

Show-Step "5. Keep asking. A USER may send 10 at once, then one every 6 seconds"
1..12 | ForEach-Object { Send-Request $user ("request {0,2}" -f $_) }

Show-Step "6. What a blocked client is told"
curl.exe -s -H "Authorization: Bearer $user" "$BaseUrl/api/test" | ForEach-Object { Write-Host "  " $_ }

Show-Step "7. An ADMIN has a separate, larger limit and is not affected"
Send-Request (Get-Token "demo-admin" $values.DEMO_ADMIN_PASSWORD) "admin     "

Show-Step "8. Wait 7 seconds. The USER gets a token back"
Start-Sleep 7
Send-Request $user "request   "
Write-Host ""
