# install.sh for Windows: puts muse-echo.apk on the Echo, allows what it needs and makes it the home screen.
# Running it again updates the app and keeps the pairing.
#   powershell -ExecutionPolicy Bypass -File install.ps1            update, or first install without a token
#   powershell -ExecutionPolicy Bypass -File install.ps1 -Token     also asks for your Muse SDK token and hands it to the app
#   ... -Serial <serial or address:5555>                            if more than one device is connected
# The token is typed without being shown. It is never printed, and the copy on this computer is deleted again.
param([switch]$Token, [string]$Serial = '')
$pkg = 'com.musenative.app'
function Stop-Here($why) { Write-Host $why -ForegroundColor Red; exit 1 }

$apk = @('muse-echo.apk', 'build\muse-echo.apk') | ForEach-Object { Join-Path $PSScriptRoot $_ } | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $apk) { Stop-Here 'muse-echo.apk is missing. Unzip the whole download and run install.ps1 from that folder.' }
$adb = (Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $adb) { Stop-Here 'adb was not found. Run "winget install Google.PlatformTools", open a new PowerShell window and try again.' }

# Windows PowerShell 5.1 turns what a program writes to its error output into errors. Join both here, and go by the exit code.
function Run-Adb { $all = & $adb @args 2>&1 | ForEach-Object { "$_" }; $script:code = $LASTEXITCODE; ($all -join "`n").Trim() }
function Echo-Adb { Run-Adb -s $Serial @args }
function Must { $out = Echo-Adb @args; if ($script:code -ne 0) { Stop-Here "This did not work: adb $args`n$out" } }

$null = Run-Adb start-server      # its start-up lines would otherwise end up in the first answer
if (-not $Serial) {
    $found = @((Run-Adb devices) -split "`n" | Where-Object { $_ -match '^(\S+)\tdevice\s*$' } | ForEach-Object { ($_ -split "`t")[0] })
    if ($found.Count -ne 1) { Stop-Here 'Expected exactly one device in "adb devices". Connect the Echo and allow this computer on its screen, or name it with -Serial.' }
    $Serial = $found[0]
}
if ((Echo-Adb shell getprop ro.product.device) -ne 'cronos') { Stop-Here "$Serial is not an Echo Show 5 (2nd generation), or it does not answer. Nothing was changed." }

$out = Echo-Adb install -r $apk
if ($script:code -ne 0) {
    Write-Host $out
    if ($out -match 'UPDATE_INCOMPATIBLE|signatures do not match') {
        Stop-Here 'The app on the Echo was signed with another key, so it is not from this download. "adb uninstall com.musenative.app" removes it, but then you have to pair again.'
    }
    Stop-Here 'The app was not installed.'
}
foreach ($p in 'RECORD_AUDIO', 'ACCESS_FINE_LOCATION') { Must shell pm grant $pkg "android.permission.$p" }    # location: Android asks for it before Bluetooth pairing
Must shell cmd package set-home-activity "$pkg/.MainActivity"
Must shell svc power stayon true                                                                              # the app dims the screen by itself
Must shell settings put secure screensaver_enabled 0
Must shell svc bluetooth enable
Must shell am start -n "$pkg/.MainActivity"
Write-Host 'Installed, and set as the home screen.'

if ($Token) {
    $typed = Read-Host -AsSecureString 'Muse SDK token (starts with mgst_, not shown)'
    $plain = (New-Object Net.NetworkCredential('', $typed)).Password.Trim()
    if ($plain -cnotmatch '^mgst_\S+$') { Stop-Here 'That is not an SDK token. Get one at https://gadgets.muse.ai/settings/sdk-tokens and run this again.' }
    $file = [IO.Path]::GetTempFileName()                                                                      # in the private temp folder of this user
    try {
        [IO.File]::WriteAllText($file, "$plain`n")                                                            # UTF-8 without a byte order mark
        $plain = $null
        Start-Sleep 3                                                                                         # the app makes its folder when it starts
        $out = Echo-Adb push $file "/sdcard/Android/data/$pkg/files/sdk_token"
        if ($script:code -ne 0) { Stop-Here "The token could not be handed over:`n$out" }
    } finally { Remove-Item $file -Force }
    Must shell am force-stop $pkg
    Must shell am start -n "$pkg/.MainActivity"                                                               # a fresh start moves the token into private storage
    Write-Host 'Token handed over. The Echo now shows which device to add in the Muse app on your phone.'
}
