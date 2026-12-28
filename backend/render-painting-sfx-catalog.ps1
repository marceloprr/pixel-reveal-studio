# Builds a labeled catalog MP4 of every painting SFX under res/audio/sfx/painting/.
# Each clip: spoken "Number N, name", then the sound twice, with on-screen number + filename.
# Usage:  powershell -NoProfile -ExecutionPolicy Bypass -File backend\render-painting-sfx-catalog.ps1

$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$paintingDir = Join-Path $repoRoot "res\audio\sfx\painting"
$outMp4 = Join-Path $repoRoot "res\audio\sfx\painting-sfx-catalog.mp4"
$work = Join-Path $env:TEMP ("painting-sfx-catalog-" + [guid]::NewGuid().ToString("N"))

function Find-Ffmpeg {
    if ($env:FFMPEG_PATH -and (Test-Path $env:FFMPEG_PATH)) { return $env:FFMPEG_PATH }
    $winget = Join-Path $env:LOCALAPPDATA "Microsoft\WinGet\Packages"
    if (Test-Path $winget) {
        $hit = Get-ChildItem -Path $winget -Filter ffmpeg.exe -Recurse -ErrorAction SilentlyContinue |
            Select-Object -First 1 -ExpandProperty FullName
        if ($hit) { return $hit }
    }
    $cmd = Get-Command ffmpeg -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw "FFmpeg not found. Install with: winget install --id Gyan.FFmpeg -e"
}

function Invoke-Ffmpeg {
    param([string]$Ffmpeg, [string[]]$FfArgs)
    $errFile = Join-Path $work "ffmpeg-err.log"
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $Ffmpeg @FfArgs 2>$errFile | Out-Null
    $code = $LASTEXITCODE
    $ErrorActionPreference = $prev
    if ($code -ne 0) {
        $err = Get-Content $errFile -Raw -ErrorAction SilentlyContinue
        throw "ffmpeg exit $code`n$err"
    }
}

$ffmpeg = Find-Ffmpeg
New-Item -ItemType Directory -Path $work -Force | Out-Null

Add-Type -AssemblyName System.Speech
$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
try { $synth.SelectVoice("Microsoft Zira Desktop") } catch {}
$synth.Rate = -1
$synth.Volume = 100

$files = Get-ChildItem -Path $paintingDir -File |
    Where-Object { $_.Extension -match '\.(mp3|wav|m4a)$' } |
    Sort-Object Name

if ($files.Count -eq 0) {
    throw "No painting SFX found in $paintingDir"
}

Write-Host "Found $($files.Count) painting sounds in $paintingDir"
Write-Host "FFmpeg: $ffmpeg"
Write-Host "Work:   $work"
Write-Host ""

# Title TTS
$titleWav = Join-Path $work "title-tts.wav"
$synth.SetOutputToWaveFile($titleWav)
$synth.Speak("Painting sound catalog. $($files.Count) sounds. Listen for strange noise.")
$synth.SetOutputToNull()

$font = 'C\\:/Windows/Fonts/arialbd.ttf'
$fontLight = 'C\\:/Windows/Fonts/arial.ttf'
$segPaths = New-Object System.Collections.Generic.List[string]

function New-LabeledClip {
    param(
        [string]$LabelMain,
        [string]$LabelSub,
        [string]$AudioWav,
        [string]$OutMp4
    )
    # Spaces in drawtext text= must be escaped as \  (backslash-space)
    $mainEsc = ($LabelMain -replace '\\', '/' -replace ':', '\:' -replace '%', '\%' -replace ' ', '\ ')
    $subEsc = ($LabelSub -replace '\\', '/' -replace ':', '\:' -replace '%', '\%' -replace ' ', '\ ')
    $vf = "drawtext=fontfile=${font}:text=${mainEsc}:fontsize=56:fontcolor=white:x=(w-text_w)/2:y=(h-text_h)/2-36," +
          "drawtext=fontfile=${fontLight}:text=${subEsc}:fontsize=28:fontcolor=0xaaaaaa:x=(w-text_w)/2:y=(h-text_h)/2+40"
    Invoke-Ffmpeg -Ffmpeg $ffmpeg -FfArgs @(
        "-hide_banner", "-loglevel", "error", "-y",
        "-f", "lavfi", "-i", "color=c=0x12141a:s=1280x720:r=30",
        "-i", $AudioWav,
        "-vf", $vf,
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast",
        "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "1",
        "-shortest",
        $OutMp4
    )
}

# Mix announce + sfx + gap + sfx into one WAV via ffmpeg
function New-SegmentAudio {
    param(
        [string]$TtsWav,
        [string]$SfxFile,
        [string]$OutWav
    )
    $fc = '[0:a]aformat=sample_rates=48000:channel_layouts=mono,volume=1.0,apad=pad_dur=0.25[ann];' +
        '[1:a]aformat=sample_rates=48000:channel_layouts=mono,volume=1.25,apad=pad_dur=0.4[sfx1];' +
        '[2:a]aformat=sample_rates=48000:channel_layouts=mono,volume=1.25,apad=pad_dur=0.85[sfx2];' +
        '[ann][sfx1][sfx2]concat=n=3:v=0:a=1[a]'
    Invoke-Ffmpeg -Ffmpeg $ffmpeg -FfArgs @(
        "-hide_banner", "-loglevel", "error", "-y",
        "-i", $TtsWav,
        "-i", $SfxFile,
        "-i", $SfxFile,
        "-filter_complex", $fc,
        "-map", "[a]",
        $OutWav
    )
}

$titleAudio = Join-Path $work "title-audio.wav"
Invoke-Ffmpeg -Ffmpeg $ffmpeg -FfArgs @(
    "-hide_banner", "-loglevel", "error", "-y",
    "-i", $titleWav,
    "-af", "aformat=sample_rates=48000:channel_layouts=mono,apad=pad_dur=0.7",
    $titleAudio
)
$titleMp4 = Join-Path $work "seg-00.mp4"
New-LabeledClip -LabelMain "Painting SFX catalog" `
    -LabelSub "$($files.Count) sounds - number + name + sample x2" `
    -AudioWav $titleAudio -OutMp4 $titleMp4
$segPaths.Add($titleMp4)

$index = 0
foreach ($file in $files) {
    $index++
    $stem = [System.IO.Path]::GetFileNameWithoutExtension($file.Name)
    $spoken = ($stem -replace '-', ' ')
    $announceText = "Number $index. $spoken."

    Write-Host ("[{0,2}/{1}] {2}" -f $index, $files.Count, $file.Name)

    $ttsWav = Join-Path $work ("tts-{0:D2}.wav" -f $index)
    $synth.SetOutputToWaveFile($ttsWav)
    $synth.Speak($announceText)
    $synth.SetOutputToNull()

    $mixWav = Join-Path $work ("mix-{0:D2}.wav" -f $index)
    New-SegmentAudio -TtsWav $ttsWav -SfxFile $file.FullName -OutWav $mixWav

    $segMp4 = Join-Path $work ("seg-{0:D2}.mp4" -f $index)
    New-LabeledClip -LabelMain ("{0}  -  {1}" -f $index, $stem) `
        -LabelSub "painting SFX catalog" `
        -AudioWav $mixWav -OutMp4 $segMp4
    $segPaths.Add($segMp4)
}

$synth.Dispose()

$concatList = Join-Path $work "concat.txt"
$lines = foreach ($p in $segPaths) {
    $escaped = ($p -replace '\\', '/')
    "file '$escaped'"
}
$lines | Set-Content -Path $concatList -Encoding ascii

Invoke-Ffmpeg -Ffmpeg $ffmpeg -FfArgs @(
    "-hide_banner", "-loglevel", "error", "-y",
    "-f", "concat", "-safe", "0", "-i", $concatList,
    "-c", "copy",
    $outMp4
)

Remove-Item -Recurse -Force $work
Write-Host ""
Write-Host "Wrote $outMp4"
Get-Item $outMp4 | Format-List FullName, Length, LastWriteTime
