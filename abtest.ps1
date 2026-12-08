# ConeChunkLoader A/B test runner (ASCII only for PowerShell 5.1)
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode on
#   powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode off
#
# Steps:
#   1. Delete world, set fixed seed
#   2. Rewrite config enabled = true/false
#   3. Start runServer with MSPT logging
#   4. Mineflayer bot flies straight at 33 b/s for 60s, then sends /stop
#   5. Results: runserver_<mode>.log / bot_<mode>.log
param(
  [Parameter(Mandatory = $true)][ValidateSet('on', 'off')][string]$Mode,
  [double]$Speed = 33,
  [int]$Seconds = 60,
  [long]$Seed = 12345
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$serverDir = Join-Path $root 'runs\server'

# --- 0. clean up leftovers from previous runs ---
$listener = Get-NetTCPConnection -LocalPort 25565 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if ($listener) {
  Write-Host "[abtest] port 25565 is held by pid=$($listener.OwningProcess), killing it"
  Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 2
}

# --- 1. fresh world + fixed seed ---
$world = Join-Path $serverDir 'world'
if (Test-Path $world) { Remove-Item -Recurse -Force $world }
$props = Join-Path $serverDir 'server.properties'
$lines = @(Get-Content $props)
$found = $false
$lines = $lines | ForEach-Object {
  if ($_ -match '^level-seed=') { $found = $true; "level-seed=$Seed" } else { $_ }
}
if (-not $found) { $lines += "level-seed=$Seed" }
Set-Content -Path $props -Value $lines -Encoding ascii

# --- 2. config enabled flag (write UTF-8 WITHOUT BOM; BOM breaks night-config) ---
$cfg = Join-Path $serverDir 'config\conechunkloader-server.toml'
$enabledVal = 'false'
if ($Mode -eq 'on') { $enabledVal = 'true' }
$content = Get-Content $cfg -Raw -Encoding utf8
$content = $content -replace '(?m)^enabled\s*=\s*(true|false)', "enabled = $enabledVal"
[System.IO.File]::WriteAllText($cfg, $content, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "[abtest] mode=$Mode speed=$Speed bps seconds=$Seconds seed=$Seed enabled=$enabledVal"

# --- 3. start server in background ---
$srvLog = "runserver_$Mode.log"
$srvPath = Join-Path $root $srvLog
if (Test-Path $srvPath) { Remove-Item $srvPath -ErrorAction SilentlyContinue }
$server = Start-Process -FilePath 'cmd.exe' `
  -ArgumentList "/c set JAVA_HOME=C:\tools\jdk21&& gradlew.bat runServer --no-daemon -Pconechunkloader.msptlog=true --console=plain > $srvLog 2>&1" `
  -WorkingDirectory $root -PassThru -WindowStyle Hidden
Write-Host "[abtest] server starting (pid=$($server.Id))..."

# --- 4. run bot (retries connection, sends /stop at the end) ---
$botLog = Join-Path $root "bot_$Mode.log"
node bot/autobot.mjs 127.0.0.1 25565 $Speed $Seconds 0 2>&1 | Tee-Object -FilePath $botLog

# --- 5. wait for server exit ---
# Wait-Process returns null even on success, so it cannot be used as a flag.
# Use Process.WaitForExit(ms) which returns $true/$false properly.
$exited = $server.WaitForExit(180000)
if (-not $exited) {
  Write-Host '[abtest] WARN: server did not exit in 180s, killing it'
  Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue
  # killing the cmd wrapper leaves the java child alive; kill the port holder too
  $listener = Get-NetTCPConnection -LocalPort 25565 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($listener) {
    Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue
  }
}

# --- 6. summary ---
$msptLines = @(Select-String -Path $srvPath -Pattern '\[Mspt\] tick=(\d+) avg=([\d.]+)ms avgMax=([\d.]+)ms windowMax=([\d.]+)ms')
if ($msptLines.Count -gt 0) {
  $avgs = @()
  $maxes = @()
  foreach ($m in $msptLines) {
    $avgs += [double]$m.Matches[0].Groups[2].Value
    $maxes += [double]$m.Matches[0].Groups[4].Value
  }
  $sortedMax = $maxes | Sort-Object
  $p95Idx = [int][math]::Floor($sortedMax.Count * 0.95)
  if ($p95Idx -ge $sortedMax.Count) { $p95Idx = $sortedMax.Count - 1 }
  $avgMax = ($avgs | Measure-Object -Maximum).Maximum
  $avgMean = ($avgs | Measure-Object -Average).Average
  $wMax = ($maxes | Measure-Object -Maximum).Maximum
  Write-Host ("[abtest] MSPT samples: {0}" -f $sortedMax.Count)
  Write-Host ("[abtest] avg MSPT: max={0:N1} mean={1:N1}" -f $avgMax, $avgMean)
  Write-Host ("[abtest] windowMax MSPT: max={0:N1} p95={1:N1}" -f $wMax, $sortedMax[$p95Idx])
} else {
  Write-Host '[abtest] WARN: no [Mspt] lines found'
}
Write-Host "[abtest] done: $srvLog / bot_$Mode.log"
