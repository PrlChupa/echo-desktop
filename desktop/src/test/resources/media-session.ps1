# A muted, looping media session in a process of its own, as another app would have: for
# OtherMediaLiveTest. ECHO_TITLE names it; it ends by itself after ECHO_SECONDS (or when killed).
$Title = $env:ECHO_TITLE
$Artist = "" + $env:ECHO_ARTIST
$Seconds = [int]("0" + $env:ECHO_SECONDS)
if ($Seconds -le 0) { $Seconds = 60 }
$wav = Join-Path $env:TEMP "echo-other-media-$PID.wav"
$rate = 8000; $n = $rate * 5
$ms = New-Object IO.MemoryStream; $w = New-Object IO.BinaryWriter($ms)
$w.Write([Text.Encoding]::ASCII.GetBytes("RIFF")); $w.Write([int](36 + $n*2)); $w.Write([Text.Encoding]::ASCII.GetBytes("WAVEfmt "))
$w.Write([int]16); $w.Write([int16]1); $w.Write([int16]1); $w.Write([int]$rate); $w.Write([int]($rate*2)); $w.Write([int16]2); $w.Write([int16]16)
$w.Write([Text.Encoding]::ASCII.GetBytes("data")); $w.Write([int]($n*2))
for ($i = 0; $i -lt $n; $i++) { $w.Write([int16]([Math]::Sin($i * 0.2) * 300)) }
[IO.File]::WriteAllBytes($wav, $ms.ToArray())
$null = [Windows.Media.Playback.MediaPlayer,Windows.Media.Playback,ContentType=WindowsRuntime]
$null = [Windows.Media.Core.MediaSource,Windows.Media.Core,ContentType=WindowsRuntime]
$p = New-Object Windows.Media.Playback.MediaPlayer
$item = New-Object Windows.Media.Playback.MediaPlaybackItem([Windows.Media.Core.MediaSource]::CreateFromUri([Uri]$wav))
$d = $item.GetDisplayProperties()
$d.Type = [Windows.Media.MediaPlaybackType]::Music
$d.MusicProperties.Title = $Title
$d.MusicProperties.Artist = $Artist
$item.ApplyDisplayProperties($d)
$p.IsMuted = $true
$p.IsLoopingEnabled = $true
$p.Source = $item
$p.Play()
"started $PID"
try { Start-Sleep -Seconds $Seconds } finally { Remove-Item $wav -ErrorAction SilentlyContinue }
