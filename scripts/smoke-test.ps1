# Quick end-to-end check for Windows PowerShell 5+/7. Start both services first.
$ErrorActionPreference = "Stop"
$identity = "http://localhost:8081"
$chat = "http://localhost:8082"
$suffix = -join ((97..122) | Get-Random -Count 6 | ForEach-Object { [char]$_ })

function Post($url, $body, $token) {
    $headers = @{}
    if ($token) { $headers["Authorization"] = "Bearer $token" }
    Invoke-RestMethod -Method Post -Uri $url -Headers $headers -ContentType "application/json" -Body ($body | ConvertTo-Json)
}

$aliceName = "alice_$suffix"; $bobName = "bob_$suffix"
Post "$identity/api/auth/register" @{ username = $aliceName; email = "$aliceName@example.com"; password = "alice-password-1" } $null | Out-Null
Post "$identity/api/auth/register" @{ username = $bobName;   email = "$bobName@example.com";   password = "bob-password-1" }   $null | Out-Null
$alice = Post "$identity/api/auth/login" @{ username = $aliceName; password = "alice-password-1" } $null
$bob   = Post "$identity/api/auth/login" @{ username = $bobName;   password = "bob-password-1" }   $null

$conv = Post "$chat/api/conversations/private" @{ targetUserId = $bob.userId } $alice.accessToken
$cmid = [guid]::NewGuid().ToString()
$m1 = Post "$chat/api/messages" @{ clientMessageId = $cmid; conversationId = $conv.id; content = "hello" } $alice.accessToken
$m2 = Post "$chat/api/messages" @{ clientMessageId = $cmid; conversationId = $conv.id; content = "hello" } $alice.accessToken

if ($m1.messageId -ne $m2.messageId) { throw "FAIL: retry created a second message" }
$history = Invoke-RestMethod -Uri "$chat/api/conversations/$($conv.id)/messages?after=0" -Headers @{ Authorization = "Bearer $($bob.accessToken)" }
if ($history.messages.Count -ne 1) { throw "FAIL: expected exactly 1 message, got $($history.messages.Count)" }
Write-Host "OK: registered, logged in, private chat created, retry was idempotent, history returned 1 message."
