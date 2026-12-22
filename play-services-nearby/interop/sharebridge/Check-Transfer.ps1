param([string]$ReceivedFile)
$ErrorActionPreference = 'Stop'
$source = Join-Path $PSScriptRoot 'nearby-test.bin'
if (!$ReceivedFile) {
    $bytes = New-Object byte[] 1048593
    ([Random]::new(1272)).NextBytes($bytes)
    [IO.File]::WriteAllBytes($source,$bytes)
    Write-Output "Generated $source"
    Get-FileHash -LiteralPath $source -Algorithm SHA256
    exit 0
}
$dest = (Get-Item -LiteralPath $ReceivedFile).FullName
if ($dest -eq $source) { throw 'Choose a separate copy retrieved from the receiving device.' }
$expected = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
$actual = (Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash
Write-Output "Expected $expected"
Write-Output "Received $actual"
if ($expected -ne $actual) { throw 'File contents differ.' }
Write-Output 'PASS - identical bytes. Verify the actual transport separately.'
