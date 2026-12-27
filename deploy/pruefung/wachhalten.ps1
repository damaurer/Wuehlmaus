# Prüft das Programm für den LLM-PC unter Windows, als Administrator und mit Python. Ob Windows wach bleibt, sagt
# „powercfg /requests“. Einschlafen kann ein Rechner bei GitHub nicht.
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..\..')
$port = 18099
$arbeit = Join-Path $env:TEMP "wachhalten-$PID"
New-Item $arbeit -ItemType Directory | Out-Null
$stand = Join-Path $arbeit 'stand'
$programm = Join-Path $arbeit 'wuehlmaus-wachhalten.ps1'

function Test-Wach { (powercfg /requests | Out-String) -match '(?s)SYSTEM:(.*?)AWAYMODE:' -and $Matches[1] -match 'powershell\.exe' }
function Wait-Fuer([string]$Fehler, [scriptblock]$Bedingung) {
    foreach ($i in 1..60) {
        if (& $Bedingung) { return }
        Start-Sleep -Milliseconds 500
    }
    powercfg /requests | Out-Host
    Get-ScheduledTask -TaskName 'Wuehlmaus LLM-PC' -ErrorAction SilentlyContinue | Get-ScheduledTaskInfo | Out-Host
    throw $Fehler
}

# Wie die App: Adresse und Schlüssel einsetzen, mit BOM speichern
$inhalt = [IO.File]::ReadAllText((Resolve-Path 'frontend/public/llm-pc/wuehlmaus-wachhalten.ps1')).
    Replace('{{ADRESSE}}', "http://127.0.0.1:$port").Replace('{{SCHLUESSEL}}', 'geheim').
    Replace('$Takt = 5', '$Takt = 1').Replace('$Schonfrist = 300', '$Schonfrist = 5')
[IO.File]::WriteAllText($programm, $inhalt, (New-Object Text.UTF8Encoding $true))
Set-Content $stand 'ja' -Encoding ascii
$server = Start-Process python -ArgumentList 'deploy/pruefung/bedarf.py', $port, $stand -PassThru -NoNewWindow
try {
    if (Test-Wach) { throw 'Schon vorher hält etwas den PC wach.' }
    # Genau der Befehl, den die App nennt
    powershell -ExecutionPolicy Bypass -File $programm -Einrichten
    if ($LASTEXITCODE -ne 0) { throw 'Das Einrichten scheitert.' }
    Wait-Fuer 'Der PC bleibt nicht wach.' { Test-Wach }
    Start-Sleep -Seconds 8 # länger als die Schonfrist
    if (-not (Test-Wach)) { throw 'Der PC bleibt nur kurz wach, obwohl das LLM noch gebraucht wird.' }
    $konto = (Get-ScheduledTask -TaskName 'Wuehlmaus LLM-PC').Principal.UserId
    if ($konto -notmatch 'LOCAL SERVICE|S-1-5-19') { throw "Das Programm läuft als $konto." }

    Set-Content $stand 'nein' -Encoding ascii
    Wait-Fuer 'Der PC bleibt wach, obwohl niemand das LLM braucht.' { -not (Test-Wach) }
    Set-Content $stand 'ja' -Encoding ascii
    Wait-Fuer 'Wird das LLM wieder gebraucht, bleibt der PC nicht wach.' { Test-Wach }
    Set-Content $stand 'kaputt' -Encoding ascii
    Wait-Fuer 'Ohne Antwort der Wühlmaus bleibt der PC für immer wach.' { -not (Test-Wach) }
    Set-Content $stand 'ja' -Encoding ascii
    Wait-Fuer 'Kommt die Wühlmaus zurück, bleibt der PC nicht wach.' { Test-Wach }

    powershell -ExecutionPolicy Bypass -File $programm -Entfernen
    Wait-Fuer 'Nach dem Entfernen bleibt der PC wach.' { -not (Test-Wach) }
    if (Test-Path (Join-Path $env:ProgramFiles 'Wuehlmaus')) { throw 'Nach dem Entfernen bleibt etwas liegen.' }
    'Windows: Der PC bleibt wach, solange das LLM gebraucht wird, und danach gilt wieder der Energiesparplan.'
} finally {
    Stop-Process -Id $server.Id
}
