# Runs the Postman collection from the command line with Newman (needs Node.js).
# Start the app first. Passwords are read from .env.
param([string]$BaseUrl = "http://localhost:8080")

$values = Get-Content "$PSScriptRoot/../.env" -Raw | ConvertFrom-StringData
# npx.cmd on Windows, because the npx.ps1 wrapper loses the variables used below.
$npx = if ($env:OS -eq "Windows_NT") { "npx.cmd" } else { "npx" }
& $npx --yes newman@6 run "$PSScriptRoot/postman/rate-limiter.postman_collection.json" `
    --env-var "baseUrl=$BaseUrl" `
    --env-var "userPassword=$($values.DEMO_USER_PASSWORD)" `
    --env-var "adminPassword=$($values.DEMO_ADMIN_PASSWORD)"
exit $LASTEXITCODE
