# Finds the Windows media session titled $env:ECHO_TITLE, prints "title|artist|status|thumbnail",
# then presses $env:ECHO_PRESS (toggle, next, previous) in it, as the volume flyout or a media key would.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
function Await($op, [type]$type) {
    $task = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
    $null = $task.Wait(10000)
    $task.Result
}
$manager = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
for ($i = 0; $i -lt 50; $i++) {
    foreach ($session in $manager.GetSessions()) {
        $props = Await ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
        # Windows fetches a cover given by URL on its own, a moment later: give it up to 10 s.
        if ($props.Title -eq $env:ECHO_TITLE -and ($null -ne $props.Thumbnail -or $i -ge 49)) {
            $status = $session.GetPlaybackInfo().PlaybackStatus
            "$($props.Title)|$($props.Artist)|$status|$($null -ne $props.Thumbnail)"
            switch ($env:ECHO_PRESS) {
                'toggle' { $null = Await ($session.TryTogglePlayPauseAsync()) ([bool]) }
                'next' { $null = Await ($session.TrySkipNextAsync()) ([bool]) }
                'previous' { $null = Await ($session.TrySkipPreviousAsync()) ([bool]) }
            }
            exit 0
        }
    }
    Start-Sleep -Milliseconds 200
}
"not found"
exit 1
