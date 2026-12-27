<#
Hält diesen PC wach, solange die Wühlmaus sein LLM braucht. Danach gilt wieder der Energiesparplan von Windows.
Schlafen legt dieses Programm den PC nie, und an Maus und Tastatur ändert es nichts.

  -Einrichten   startet es künftig mit dem PC, auch ohne Anmeldung. Braucht ein Terminal als Administrator
  -Entfernen    macht das rückgängig
  ohne Angabe   läuft es, bis das Fenster zugeht
#>
param([switch]$Einrichten, [switch]$Entfernen)

$Adresse = '{{ADRESSE}}'
$Schluessel = '{{SCHLUESSEL}}'

# In Sekunden. So oft fragt es nach, und so lange bleibt der PC nach dem Aufwachen und ohne Antwort noch wach.
$Takt = 5
$Schonfrist = 300

$ErrorActionPreference = 'Stop'
$Aufgabe = 'Wuehlmaus LLM-PC'
$Ordner = Join-Path $env:ProgramFiles 'Wuehlmaus'
$Ziel = Join-Path $Ordner 'wuehlmaus-wachhalten.ps1'

if ($Einrichten -or $Entfernen) {
    $ich = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
    if (-not $ich.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        Write-Host 'Öffne dafür ein Terminal als Administrator.'
        exit 1
    }
    if (Get-ScheduledTask -TaskName $Aufgabe -ErrorAction SilentlyContinue) {
        Stop-ScheduledTask -TaskName $Aufgabe
        Unregister-ScheduledTask -TaskName $Aufgabe -Confirm:$false
    }
}
if ($Entfernen) {
    if (Test-Path $Ziel) { Remove-Item $Ziel }
    if ((Test-Path $Ordner) -and -not (Get-ChildItem $Ordner -Force)) { Remove-Item $Ordner }
    Write-Host 'Entfernt. Dieser PC richtet sich wieder allein nach seinem Energiesparplan.'
    exit 0
}
if ($Einrichten) {
    # In diesen Ordner darf nur ein Administrator schreiben. Sonst könnte jeder am PC austauschen, was da läuft.
    New-Item $Ordner -ItemType Directory -Force | Out-Null
    if ($PSCommandPath -ne $Ziel) { Copy-Item $PSCommandPath $Ziel -Force }
    Unblock-File $Ziel
    $programm = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    $angaben = "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File `"$Ziel`""
    $regeln = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
        -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1)
    # Ein Dienstkonto mit wenig Rechten
    $konto = New-ScheduledTaskPrincipal -UserId 'NT AUTHORITY\LOCAL SERVICE' -LogonType ServiceAccount
    Register-ScheduledTask -TaskName $Aufgabe -Principal $konto -Settings $regeln `
        -Trigger (New-ScheduledTaskTrigger -AtStartup) `
        -Action (New-ScheduledTaskAction -Execute $programm -Argument $angaben) | Out-Null
    Start-ScheduledTask -TaskName $Aufgabe
    Write-Host 'Eingerichtet. Das Programm läuft jetzt und künftig nach jedem Start.'
    exit 0
}

Add-Type -Namespace Wuehlmaus -Name Energie -MemberDefinition @'
[DllImport("kernel32.dll", SetLastError = true)]
public static extern uint SetThreadExecutionState(uint flags);
'@
$Normal = [uint32]2147483648 # ES_CONTINUOUS
$Wach = [uint32]2147483649 # dazu ES_SYSTEM_REQUIRED, der Bildschirm darf ausgehen

# Ob das LLM gebraucht wird. $null, wenn die Wühlmaus das gerade nicht sagt.
function Get-Bedarf {
    try {
        $anfrage = [Net.WebRequest]::Create("$Adresse/api/llm/bedarf")
        $anfrage.Proxy = $null
        $anfrage.Timeout = 4000
        $anfrage.ReadWriteTimeout = 4000
        $anfrage.Headers.Add('X-Wuehlmaus-Schluessel', $Schluessel)
        $antwort = $anfrage.GetResponse()
        try {
            $text = (New-Object IO.StreamReader($antwort.GetResponseStream())).ReadToEnd()
        } finally {
            $antwort.Close()
        }
        $script:Problem = $null
        return [bool]($text | ConvertFrom-Json).gebraucht
    } catch {
        if ($script:Problem -ne $_.Exception.Message) {
            $script:Problem = $_.Exception.Message
            Write-Host "Die Wühlmaus antwortet nicht: $script:Problem"
        }
        return $null
    }
}

$haelt = $false
$gefragt = $false
$davor = [DateTime]::UtcNow
$bis = $davor.AddSeconds($Schonfrist)
while ($true) {
    $bedarf = Get-Bedarf
    $jetzt = [DateTime]::UtcNow
    $pause = ($jetzt - $davor).TotalSeconds
    # Nach einer langen Pause ist der PC gerade aufgewacht. Bis das Netzwerk wieder geht, dauert es etwas.
    if ($pause -gt 60 -or $pause -lt 0) {
        $bis = $jetzt.AddSeconds($Schonfrist)
        $gefragt = $false
    }
    $davor = $jetzt
    # Ein klares Nein gilt sofort, die Wühlmaus hat den Nachlauf schon eingerechnet. Nur nach dem Aufwachen nicht.
    if ($bedarf) {
        $gefragt = $true
        $bis = $jetzt.AddSeconds($Schonfrist)
    } elseif ($bedarf -eq $false -and $gefragt) {
        $gefragt = $false
        $bis = $jetzt
    }
    $soll = $jetzt -lt $bis
    if ($soll -ne $haelt) {
        $haelt = $soll
        Write-Host $(if ($haelt) { 'Der PC bleibt wach.' } else { 'Der PC darf wieder schlafen.' })
    }
    [Wuehlmaus.Energie]::SetThreadExecutionState($(if ($haelt) { $Wach } else { $Normal })) | Out-Null
    Start-Sleep -Seconds $Takt
}
