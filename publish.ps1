# Builds, commits and publishes a GitHub release with the APK.
#
#   .\publish.ps1
#   .\publish.ps1 -VersionName 1.1 -VersionCode 2 -Notes "what changed"
#
# Requires: gh authenticated (gh auth status) and update-repo.txt = owner/name.

param(
    [int]$VersionCode = 0,
    [string]$VersionName = '',
    [string]$Notes = '',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$proj = $PSScriptRoot

$gh = (Get-Command gh.exe -ErrorAction SilentlyContinue).Source
if (-not $gh) { $gh = Join-Path $env:USERPROFILE 'android-tools\gh\bin\gh.exe' }
$git = (Get-Command git.exe -ErrorAction SilentlyContinue).Source
if (-not $git) { $git = Join-Path $env:USERPROFILE 'android-tools\git\cmd\git.exe' }

$repo = (Get-Content (Join-Path $proj 'update-repo.txt') -Raw).Trim()
if (-not $repo) { throw 'update-repo.txt is empty (expected owner/name)' }

$verFile = Join-Path $proj 'version.txt'
$vl = @(Get-Content $verFile | Where-Object { $_.Trim().Length -gt 0 } | ForEach-Object { $_.Trim() })
$code = if ($VersionCode -gt 0) { $VersionCode } else { [int]$vl[0] }
$name = if ($VersionName) { $VersionName } else { $vl[1] }
[IO.File]::WriteAllText($verFile, "$code`r`n$name`r`n", (New-Object Text.UTF8Encoding($false)))

if (-not $SkipBuild) {
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $proj 'build.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'build failed' }
}

$apk = Join-Path $proj 'my-open-vpn.apk'
if (-not (Test-Path $apk)) { throw "missing $apk" }

$out = Join-Path $env:TEMP ("myopenvpn-release-" + (Get-Date).ToString('yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force $out | Out-Null
$asset = Join-Path $out "My-OpenVPN-$name.apk"
Copy-Item $apk $asset -Force

if (-not $Notes) {
    $Notes = "My OpenVPN $name`n`nTwo real engines in one app: OpenVPN 3 (libovpn3) and AmneziaWG 3.1 (libwg-go + official amnezia-vpn/awg-android). Only one profile is active at a time; every profile is labelled 'OpenVPN' or 'AmneziaWG' in the list. Import .ovpn or AmneziaWG .conf, per-app split tunneling works for both.`n`nNew in 1.5: optional config sync. Local VPN and profiles work without any login; the sync screen can log in to our own HTTPS server, upload a profile, then download it on another device. Configs are encrypted at rest (AES-256-GCM), password is stored as a scrypt hash, access uses a 30-day bearer token. Sync is manual: upload/list/download/delete. 1.5 also revokes tokens on password change, enforces Unicode-aware unique names, caps storage, fails fast on a missing master key, and fixes the backup/restore paths.`n`nOpenVPN was verified on an Android 13 emulator with a real profile (TLS 1.3, TUN, traffic, allow/deny UIDs, clean disconnect). AmneziaWG 3.1 config parsing and UAPI generation are covered by a desktop test; the native libwg-go.so is taken unmodified from the official AmneziaWG 3.1.20260814 release. The sync server passed pytest and live HTTPS upload/list/download/delete tests. See README.md for limitations and verification details. Server credentials are not published."
}
$notesFile = Join-Path $out 'notes.md'
[IO.File]::WriteAllText($notesFile, $Notes, (New-Object Text.UTF8Encoding($false)))

if (Test-Path (Join-Path $proj '.git')) {
    Push-Location $proj
    & $git add -A
    & $git -c user.name='My OpenVPN' -c user.email='myopenvpn@local' commit -m "Release $name" | Out-Null
    & $git push origin HEAD
    if ($LASTEXITCODE -ne 0) {
        Pop-Location
        throw 'git push failed'
    }
    Pop-Location
}

$tag = "v$name"
$sha = (& $git -C $proj rev-parse HEAD).Trim()
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& $gh release view $tag -R $repo 2>&1 | Out-Null
if ($LASTEXITCODE -eq 0) {
    Write-Host "release $tag exists - deleting and recreating"
    & $gh release delete $tag -R $repo --yes --cleanup-tag 2>&1 | Out-Null
}
$ErrorActionPreference = $prevEap

& $gh release create $tag $asset -R $repo --target $sha --title "My OpenVPN $name" --notes-file $notesFile --latest
if ($LASTEXITCODE -ne 0) { throw 'gh release create failed' }
$target = (& $gh release view $tag -R $repo --json targetCommitish -q .targetCommitish).Trim()
if ($target -ne $sha) { throw "release target $target != $sha" }

Write-Host ""
Write-Host "  https://github.com/$repo/releases/tag/$tag" -ForegroundColor Green
Write-Host ""
