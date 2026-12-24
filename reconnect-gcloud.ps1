<#
.SYNOPSIS
    Reconnects a paired Logitech G Cloud (GR0006) BLE Xbox Controller to Windows 11 XInput.
.DESCRIPTION
    Performs a short active BLE scan (to resolve the G Cloud's rotating RPA) and refreshes
    GATT services via Windows' built-in WinRT Bluetooth APIs (zero extra PC installs).
#>
param(
    [string]$DeviceName = "GR0006",
    [int]$TimeoutSeconds = 8
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$exePath = Join-Path $root "build\gcloud-reconnect.exe"
$csPath = Join-Path $root "windows\reconnect\GCloudReconnect.cs"

if (-not (Test-Path $exePath) -or ((Get-Item $csPath).LastWriteTime -gt (Get-Item $exePath).LastWriteTime)) {
    New-Item -ItemType Directory -Force -Path (Join-Path $root "build") | Out-Null
    $fw = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319"
    & "$fw\csc.exe" /nologo /optimize+ /out:$exePath `
        /r:C:\Windows\System32\WinMetadata\Windows.Devices.winmd `
        /r:C:\Windows\System32\WinMetadata\Windows.Foundation.winmd `
        /r:"$fw\System.Runtime.WindowsRuntime.dll" `
        /r:"$fw\System.Runtime.dll" `
        /r:"$fw\System.Runtime.InteropServices.WindowsRuntime.dll" `
        $csPath
    if ($LASTEXITCODE -ne 0) { throw "Failed to compile gcloud-reconnect.exe" }
}

& $exePath -name $DeviceName -timeout $TimeoutSeconds
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$tester = Join-Path $root "build\xinput-tester.exe"
if (Test-Path $tester) {
    for ($i = 0; $i -lt 10; $i++) {
        Start-Sleep -Milliseconds 500
        $out = & $tester -seconds 0 2>&1
        if ($LASTEXITCODE -eq 0) {
            Write-Output $out
            exit 0
        }
    }
    Write-Output $out
}
