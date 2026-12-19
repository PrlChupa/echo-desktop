# Run by the installer before it touches any file: asks a running Echo (often hidden in the
# tray) to save and exit, and stops it if it does not go within a few seconds. Without this
# Windows cannot replace the locked libraries, asks for a restart and leaves Echo broken.
# The app's and vendor's names below are filled in by prepareInstallerResources (build.gradle.kts).
$app = '@APP@'
# Where Echo is: the folder the listener chose (remembered by the installer, see main.wxs), and
# the usual one, where every version before the choice was.
$dirs = @(Join-Path $env:LOCALAPPDATA "$app\")
try {
    $chosen = (Get-ItemProperty -Path "HKCU:\Software\@VENDOR@\$app" -Name InstallDir -ErrorAction Stop).InstallDir
    if ($chosen) { $dirs += $chosen.TrimEnd('\') + '\' }
} catch {}
function Get-Echo {
    Get-Process -Name $app -ErrorAction SilentlyContinue | Where-Object {
        $path = $_.Path
        $path -and ($dirs | Where-Object { $path.StartsWith($_, [StringComparison]::OrdinalIgnoreCase) })
    }
}
# The class archive Echo writes for a faster start (app\app.jsa, see build.gradle.kts) belongs to
# the files being replaced: Java would keep refusing it and never write a new one. Without it the
# new version writes its own as it first exits.
function Remove-Archive { foreach ($d in $dirs) { Remove-Item (Join-Path $d 'app\app.jsa') -Force -ErrorAction SilentlyContinue } }
if (-not (Get-Echo)) { Remove-Archive; exit 0 }
try {
    # SingleInstance.QUIT; versions before 1.0.8 just show their window and get stopped below.
    $port = (Get-Content (Join-Path $env:APPDATA 'Echo\instance.port') -Raw).Trim()
    $client = New-Object System.Net.Sockets.TcpClient('127.0.0.1', [int]$port)
    $client.GetStream().WriteByte(2)
    $client.Close()
} catch {}
for ($i = 0; $i -lt 24 -and (Get-Echo); $i++) { Start-Sleep -Milliseconds 250 }
Get-Echo | Stop-Process -Force -ErrorAction SilentlyContinue
# Let Windows release the file handles of what was just stopped.
Start-Sleep -Milliseconds 500
Remove-Archive
exit 0
