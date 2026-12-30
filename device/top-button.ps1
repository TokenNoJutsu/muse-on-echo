# top-button.sh for Windows: makes the Echo's top button only the microphone switch, not a power button as well.
# It needs Rooted debugging. One small file is added on the data partition, a factory reset removes it.
#   powershell -ExecutionPolicy Bypass -File top-button.ps1          apply, then restart the Echo
#   powershell -ExecutionPolicy Bypass -File top-button.ps1 -Undo    go back to the power button, then restart
param([switch]$Undo)
$dir = '/data/system/devices/keylayout'; $file = "$dir/gpio-privacy-button.kl"
function Stop-Here($why) { Write-Host $why -ForegroundColor Red; exit 1 }
function Run-Adb { $all = & $adb @args 2>&1 | ForEach-Object { "$_" }; $script:code = $LASTEXITCODE; ($all -join "`n").Trim() }
function Must { $out = Run-Adb @args; if ($script:code -ne 0) { Stop-Here "This did not work: adb $args`n$out" } }

$adb = (Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $adb) { Stop-Here 'adb was not found. Run "winget install Google.PlatformTools", open a new PowerShell window and try again.' }
$null = Run-Adb start-server      # its start-up lines would otherwise end up in the first answer
if ((Run-Adb shell getprop ro.product.device) -ne 'cronos') { Stop-Here 'No cronos Echo connected.' }
$null = Run-Adb root; Start-Sleep 2; $null = Run-Adb wait-for-device
if ((Run-Adb shell id -u) -ne '0') { Stop-Here 'Turn on Rooted debugging in Developer options first.' }
if ($Undo) { Must shell rm -f $file } else {
    $local = [IO.Path]::GetTempFileName()
    try { [IO.File]::WriteAllText($local, "key 116   F12`n"); Must shell mkdir -p $dir; Must push $local $file } finally { Remove-Item $local -Force }
    Must shell chown -R system:system /data/system/devices
    Must shell chmod 755 /data/system/devices $dir
    Must shell chmod 644 $file
    Must shell restorecon -R /data/system/devices
}
Must reboot
Write-Host 'Restarting the Echo.'
