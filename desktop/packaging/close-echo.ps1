# Run by the installer before it touches any file: asks a running Echo (often hidden in the
# tray) to save and exit, and stops it if it does not go within a few seconds. Without this
# Windows cannot replace the locked libraries, asks for a restart and leaves Echo broken.
$dir = Join-Path $env:LOCALAPPDATA 'Echo\'
function Get-Echo {
    Get-Process -Name Echo -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -and $_.Path.StartsWith($dir, [StringComparison]::OrdinalIgnoreCase) }
}
# The class archive Echo writes for a faster start (app\app.jsa, see build.gradle.kts) belongs to
# the files being replaced: Java would keep refusing it and never write a new one. Without it the
# new version writes its own as it first exits.
$archive = Join-Path $dir 'app\app.jsa'
if (-not (Get-Echo)) { Remove-Item $archive -Force -ErrorAction SilentlyContinue; exit 0 }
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
Remove-Item $archive -Force -ErrorAction SilentlyContinue
exit 0
