param([string]$CandidateInstaller = 'dist\Viby-windows-x64.exe')

$ErrorActionPreference = 'Stop'

if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted' -or $env:RUNNER_OS -ne 'Windows') {
  throw 'Run this install test only on a disposable GitHub-hosted Windows runner.'
}

function Save-Json($Path, $Value) {
  [IO.File]::WriteAllText($Path, ($Value | ConvertTo-Json -Depth 8))
}

function Install-Silently($Installer, $InstallDirectory) {
  # NSIS requires the /D argument last and unquoted.
  $process = Start-Process -FilePath $Installer -ArgumentList '/S', "/D=$InstallDirectory" -Wait -PassThru -WindowStyle Hidden
  if ($process.ExitCode -ne 0) { throw "Installer exited with code $($process.ExitCode)." }
}

function Open-Profile($Executable, $SettingsPath, $ExpectedVersion) {
  $process = Start-Process -FilePath $Executable -ArgumentList '--disable-gpu' -PassThru -WindowStyle Hidden
  try {
    $deadline = (Get-Date).AddSeconds(45)
    while ((Get-Date) -lt $deadline) {
      $process.Refresh()
      if ($process.HasExited) { throw "Ondavi $ExpectedVersion exited during startup." }
      $settings = Get-Content -LiteralPath $SettingsPath -Raw | ConvertFrom-Json
      if ($settings.lastSeenVersion -eq $ExpectedVersion) { return $settings }
      Start-Sleep -Milliseconds 500
    }
    throw "Ondavi $ExpectedVersion did not update the expected profile. Last seen version: $($settings.lastSeenVersion)."
  }
  finally {
    if (!$process.HasExited) {
      $null = $process.CloseMainWindow()
      if (!$process.WaitForExit(5000) -and !$process.HasExited) {
        $process.Kill()
        $process.WaitForExit()
      }
    }
  }
}

$previousVersion = '0.7.0'
$candidateVersion = (Get-Content -LiteralPath 'package.json' -Raw | ConvertFrom-Json).version
if ([version]$candidateVersion -le [version]$previousVersion) { throw 'The candidate must be newer than the baseline build.' }

$installerName = 'Viby-windows-x64.exe'
$candidatePath = (Resolve-Path -LiteralPath $CandidateInstaller).Path
$expectedHash = '710F82F7105C0B0908BD2F291CF139A0B9CA563887539121F5890F986C017956'
$previousInstaller = Join-Path $env:RUNNER_TEMP "Viby-$previousVersion.exe"
# Use the canonical repository name reported by Actions during the rename.
$releaseRepository = 'Rei-SU/Ondavi'
if ($env:GITHUB_REPOSITORY -match '^Rei-SU/[a-zA-Z0-9_.-]+$') {
  $releaseRepository = $env:GITHUB_REPOSITORY
}
Invoke-WebRequest -Uri "https://github.com/$releaseRepository/releases/download/v$previousVersion/$installerName" -OutFile $previousInstaller
if ((Get-FileHash -LiteralPath $previousInstaller).Hash -ne $expectedHash) { throw 'Published installer checksum mismatch.' }

$installDirectory = Join-Path $env:RUNNER_TEMP 'ondavi-upgrade'
$executable = Join-Path $installDirectory 'Viby.exe'
Install-Silently $previousInstaller $installDirectory

$profile = Join-Path $env:APPDATA 'Viby'
$settingsPath = Join-Path $profile 'settings.json'
$libraryPath = Join-Path $profile 'library.json'
if (Test-Path -LiteralPath $settingsPath) { throw 'Expected a fresh runner profile.' }
$null = New-Item -ItemType Directory -Path $profile -Force
Save-Json $settingsPath @{
  offlineMode = 'offline'
  autoUpdateCheck = $false
  discordPresence = $false
  launchAtLogin = $false
  volume = 0.37
  lastSeenVersion = '0.0.0'
  lastShownVersion = $previousVersion
}
Save-Json $libraryPath @{
  favorites = @(@{ id = 'upgrade-fixture'; title = 'Upgrade fixture'; artist = 'Test artist' })
  playlists = @(@{ id = 'upgrade-playlist'; name = 'Upgrade playlist'; tracks = @() })
  history = @()
  albums = @()
}
$settings = Open-Profile $executable $settingsPath $previousVersion
"Verified that the released build opened the test profile."
$libraryHash = (Get-FileHash -LiteralPath $libraryPath).Hash

# Suppress the changelog dialog so startup can record the running version.
$settings.lastShownVersion = $candidateVersion
Save-Json $settingsPath $settings
Install-Silently $candidatePath $installDirectory
$settings = Open-Profile $executable $settingsPath $candidateVersion

if ($settings.volume -ne 0.37 -or $settings.offlineMode -ne 'offline') { throw 'The upgrade changed the test settings.' }
if ((Get-FileHash -LiteralPath $libraryPath).Hash -ne $libraryHash) { throw 'The upgrade changed the test library.' }
"Verified Windows upgrade from $previousVersion to $candidateVersion and preserved profile data."
