param(
    [string]$VersionName = "",
    [int]$VersionCode = 0,
    [string]$ChangelogFa = "Performance, speed, and connection stability improvements",
    [string]$ChangelogEn = "Performance, speed, and connection stability improvements",
    [switch]$ForceUpdate,
    [switch]$PreRelease
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$ScratchRoot = Split-Path -Parent $RepoRoot
$WinSrc = Join-Path $ScratchRoot "WindRay"
$AndSrc = Join-Path $ScratchRoot "WindRay-Android"
$RelDir = Join-Path $ScratchRoot "SeyyedVPN-Release"

$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Read-Utf8([string]$p) { return [System.IO.File]::ReadAllText($p, $Utf8NoBom) }
function Write-Utf8([string]$p, [string]$c) { [System.IO.File]::WriteAllText($p, $c, $Utf8NoBom) }

# 1. Load local gitignored deploy credentials (or environment variables)
$SecretsFile = Join-Path $ScratchRoot "SeyyedVPN-Backend\.ota_secrets.json"
$LocalSecrets = if (Test-Path $SecretsFile) { (Read-Utf8 $SecretsFile) | ConvertFrom-Json } else { $null }
$GhToken = if ($env:GITHUB_TOKEN) { $env:GITHUB_TOKEN } elseif ($LocalSecrets -and $LocalSecrets.github_token) { $LocalSecrets.github_token } else { "" }
$OtaToken = if ($env:OTA_DEPLOY_TOKEN) { $env:OTA_DEPLOY_TOKEN } elseif ($LocalSecrets -and $LocalSecrets.ota_deploy_token) { $LocalSecrets.ota_deploy_token } else { "" }
$OtaUrl = if ($env:OTA_API_URL) { $env:OTA_API_URL.TrimEnd('/') } else { "https://api.itcenter.blog" }

# 2. Auto-detect or auto-increment version code so update ALWAYS sits cleanly over previous build
if ($VersionCode -le 0) {
    $liveMax = 0
    foreach ($plat in @("windows", "android")) {
        try {
            $chk = Invoke-RestMethod "$OtaUrl/api/v1/client/update-check?platform=$plat&version_code=0" -TimeoutSec 10
            if ($chk.version_code -gt $liveMax) { $liveMax = [int]$chk.version_code }
        } catch { }
    }
    $gradleTxt = Read-Utf8 (Join-Path $AndSrc "app\build.gradle.kts")
    $curCode = if ($gradleTxt -match 'versionCode\s*=\s*(\d+)') { [int]$Matches[1] } else { 251 }
    $VersionCode = [Math]::Max($curCode, $liveMax + 1)
}
if ([string]::IsNullOrWhiteSpace($VersionName)) {
    $maj = [Math]::Floor($VersionCode / 100)
    $min = [Math]::Floor(($VersionCode % 100) / 10)
    $pat = $VersionCode % 10
    $VersionName = "$maj.$min.$pat"
}

Write-Host ">>> Preparing Unified Release v$VersionName (code $VersionCode) | Force=$($ForceUpdate.IsPresent) <<<" -ForegroundColor Cyan

# 3. Stamp version across BOTH Windows & Android sources (strictly UTF-8 without BOM!)
foreach ($rootWin in @($WinSrc)) {
    if (Test-Path $rootWin) {
        $csprojTxt = (Read-Utf8 "$rootWin\WindRay.csproj") `
          -replace '<Version>[^<]+</Version>', "<Version>$VersionName</Version>" `
          -replace '<AssemblyVersion>[^<]+</AssemblyVersion>', "<AssemblyVersion>$VersionName.0</AssemblyVersion>" `
          -replace '<FileVersion>[^<]+</FileVersion>', "<FileVersion>$VersionName.$VersionCode</FileVersion>"
        Write-Utf8 "$rootWin\WindRay.csproj" $csprojTxt

        $setTxt = (Read-Utf8 "$rootWin\Models\AppSettings.cs") `
          -replace 'CurrentVersionCode\s*=\s*\d+;', "CurrentVersionCode = $VersionCode;" `
          -replace 'CurrentVersionName\s*=\s*"[^"]+";', "CurrentVersionName = `"$VersionName`";"
        Write-Utf8 "$rootWin\Models\AppSettings.cs" $setTxt

        $setupTxt = (Read-Utf8 "$rootWin\InstallerSrc\SetupProgram.cs") `
          -replace 'AssemblyVersion\("[^"]+"\)', "AssemblyVersion(`"$VersionName.$VersionCode`")" `
          -replace 'AssemblyFileVersion\("[^"]+"\)', "AssemblyFileVersion(`"$VersionName.$VersionCode`")" `
          -replace 'AppVersion\s*=\s*"[^"]+";', "AppVersion = `"$VersionName`";"
        Write-Utf8 "$rootWin\InstallerSrc\SetupProgram.cs" $setupTxt

        $uninstTxt = (Read-Utf8 "$rootWin\InstallerSrc\UninstallProgram.cs") `
          -replace 'AssemblyVersion\("[^"]+"\)', "AssemblyVersion(`"$VersionName.$VersionCode`")"
        Write-Utf8 "$rootWin\InstallerSrc\UninstallProgram.cs" $uninstTxt
    }
}

if (Test-Path $AndSrc) {
    $grdTxt = (Read-Utf8 "$AndSrc\app\build.gradle.kts") `
      -replace 'versionCode\s*=\s*\d+', "versionCode = $VersionCode" `
      -replace 'versionName\s*=\s*"[^"]+"', "versionName = `"$VersionName`""
    Write-Utf8 "$AndSrc\app\build.gradle.kts" $grdTxt

    $snTxt = (Read-Utf8 "$AndSrc\app\src\main\java\com\seyyedvpn\client\core\StorageAndNetwork.kt") `
      -replace 'CURRENT_VERSION_CODE\s*=\s*\d+', "CURRENT_VERSION_CODE = $VersionCode" `
      -replace 'CURRENT_VERSION_NAME\s*=\s*"[^"]+"', "CURRENT_VERSION_NAME = `"$VersionName`""
    Write-Utf8 "$AndSrc\app\src\main\java\com\seyyedvpn\client\core\StorageAndNetwork.kt" $snTxt
}

# 4. Sync clean source trees into Open-Source Monorepo (windows/ & android/)
Write-Host ">>> Syncing Windows & Android source trees to monorepo..."
$commonExcludeDirs = @("bin", "obj", "build", ".gradle", ".idea", ".vs", "data", "Release")
$winExcludeDirs = $commonExcludeDirs + @("core")
$robocopyExcludeFiles = @("*.jks", "*.keystore", "keystore.properties", "local.secrets.props", "local.properties", "*.gz", "*.aar", "*.svpn", "*_report.txt")

& robocopy $WinSrc (Join-Path $RepoRoot "windows") /MIR /XD @winExcludeDirs /XF @robocopyExcludeFiles /NFL /NDL /NJH /NJS | Out-Null
& robocopy $AndSrc (Join-Path $RepoRoot "android") /MIR /XD @commonExcludeDirs /XF @robocopyExcludeFiles /NFL /NDL /NJH /NJS | Out-Null

$BackSrc = Join-Path $ScratchRoot "SeyyedVPN-Backend"
if (Test-Path "$BackSrc\app.py") {
    New-Item -ItemType Directory -Force (Join-Path $RepoRoot "backend") | Out-Null
    $cleanPy = (Read-Utf8 "$BackSrc\app.py") -replace 'SeyyedVPN_v2_GoldShield_2026_#FCA311', 'OPEN_SOURCE_DEV_PEPPER'
    Write-Utf8 (Join-Path $RepoRoot "backend\app.py") $cleanPy
    Copy-Item "$BackSrc\admin.html" (Join-Path $RepoRoot "backend\admin.html") -Force
}

# 5. Build Windows Setup + Portable locally
Write-Host ">>> Building Windows Setup & Single-File Portable v$VersionName..."
New-Item -ItemType Directory -Force "$RelDir\Windows\Installer","$RelDir\Windows\Portable","$RelDir\Android" | Out-Null
Remove-Item "$RelDir\Windows\Installer\*","$RelDir\Windows\Portable\*","$RelDir\Android\*" -Recurse -Force -Confirm:$false -ErrorAction SilentlyContinue

$portStage = "$env:TEMP\svpn_pub_port"
if (Test-Path $portStage) { Remove-Item $portStage -Recurse -Force }
dotnet publish "$WinSrc\WindRay.csproj" -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:EnableCompressionInSingleFile=true `
  -p:IncludeNativeLibrariesForSelfExtract=true -p:EmbedCore=true -p:DebugType=none `
  -o $portStage -nologo
$winPortExe = "$RelDir\Windows\Portable\SeyyedVPN-Portable-v$VersionName-code$VersionCode.exe"
Copy-Item "$portStage\SeyyedVPN.exe" $winPortExe -Force
$winPortZip = "$RelDir\Windows\Portable\SeyyedVPN-Portable-v$VersionName-code$VersionCode.zip"
Compress-Archive -Path $winPortExe -DestinationPath $winPortZip -CompressionLevel Optimal -Force

$instStage = "$env:TEMP\svpn_pub_inst"
if (Test-Path $instStage) { Remove-Item $instStage -Recurse -Force }
dotnet publish "$WinSrc\WindRay.csproj" -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:EnableCompressionInSingleFile=true `
  -p:IncludeNativeLibrariesForSelfExtract=true -p:EmbedCore=false -p:DebugType=none `
  -o $instStage -nologo
Remove-Item "$instStage\*.pdb","$instStage\*.xml" -Force -ErrorAction SilentlyContinue

$csc = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
& $csc /nologo /target:winexe /optimize+ "/win32icon:$WinSrc\Assets\seyyedvpn.ico" "/out:$instStage\Uninstall.exe" "$WinSrc\InstallerSrc\UninstallProgram.cs"
$payloadZip = "$env:TEMP\svpn_pub_payload.zip"
if (Test-Path $payloadZip) { Remove-Item $payloadZip -Force }
Compress-Archive -Path "$instStage\*" -DestinationPath $payloadZip -CompressionLevel Optimal -Force

$setupStub = "$env:TEMP\svpn_pub_stub.exe"
& $csc /nologo /target:winexe /optimize+ "/win32icon:$WinSrc\Assets\seyyedvpn.ico" "/resource:$WinSrc\Assets\logo_192.png,logo.png" /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll "/out:$setupStub" "$WinSrc\InstallerSrc\SetupProgram.cs"

$winSetupExe = "$RelDir\Windows\Installer\SeyyedVPN-Setup-v$VersionName-code$VersionCode.exe"
$stubBytes = [IO.File]::ReadAllBytes($setupStub)
$zipBytes = [IO.File]::ReadAllBytes($payloadZip)
$lenBytes = [BitConverter]::GetBytes([Int64]$zipBytes.LongLength)
$magicBytes = [Text.Encoding]::ASCII.GetBytes("SVPNPKG1")
$fs = [IO.File]::Create($winSetupExe)
try {
    $fs.Write($stubBytes, 0, $stubBytes.Length)
    $fs.Write($zipBytes, 0, $zipBytes.Length)
    $fs.Write($lenBytes, 0, 8)
    $fs.Write($magicBytes, 0, 8)
} finally { $fs.Close() }
Remove-Item $portStage,$instStage,$payloadZip,$setupStub -Recurse -Force -ErrorAction SilentlyContinue

# 6. Build Signed Android APKs locally
Write-Host ">>> Building Android Signed Release APKs v$VersionName..."
$env:JAVA_HOME = "C:\Users\Mowjiii\.jdks\jdk-17.0.17+10"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$proxyArgs = @("-Dhttp.proxyHost=", "-Dhttps.proxyHost=")
if (Get-NetTCPConnection -LocalPort 15808 -State Listen -ErrorAction SilentlyContinue) {
    $proxyArgs = @("-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=15808", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=15808")
} elseif (Get-NetTCPConnection -LocalPort 10808 -State Listen -ErrorAction SilentlyContinue) {
    $proxyArgs = @("-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=10808", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=10808")
}
Push-Location $AndSrc
& .\gradlew.bat --stop 2>$null | Out-Null
Remove-Item "$AndSrc\app\build\intermediates\incremental\packageRelease" -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item "$AndSrc\app\build\outputs\apk\release\*" -Recurse -Force -ErrorAction SilentlyContinue
& .\gradlew.bat assembleRelease --no-daemon @proxyArgs
$gradleExit = $LASTEXITCODE
Pop-Location
if ($gradleExit -ne 0) { throw "Android assembleRelease failed with exit code $gradleExit" }

$andArm64Apk = "$RelDir\Android\SeyyedVPN-Android-arm64-v$VersionName-code$VersionCode.apk"
$andUnivApk = "$RelDir\Android\SeyyedVPN-Android-universal-v$VersionName-code$VersionCode.apk"
Copy-Item "$AndSrc\app\build\outputs\apk\release\app-arm64-v8a-release.apk" $andArm64Apk -Force
Copy-Item "$AndSrc\app\build\outputs\apk\release\app-universal-release.apk" $andUnivApk -Force

# 7. Commit & Push Open-Source Code to GitHub (with [skip-ota] so CI doesn't duplicate local OTA push)
$prevEap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
Push-Location $RepoRoot
git add -A
git update-index --chmod=+x android/gradlew 2>$null
$status = git status --porcelain
if ($status) {
    $commitPrefix = if ($PreRelease.IsPresent) { "Pre-Release" } else { "Release" }
    git commit -m "$commitPrefix v$VersionName (code $VersionCode): $ChangelogEn [skip-ota]"
}
$gitProxyArgs = @()
if (Get-NetTCPConnection -LocalPort 15808 -State Listen -ErrorAction SilentlyContinue) {
    $gitProxyArgs = @("-c", "http.proxy=http://127.0.0.1:15808", "-c", "https.proxy=http://127.0.0.1:15808")
} elseif (Get-NetTCPConnection -LocalPort 10808 -State Listen -ErrorAction SilentlyContinue) {
    $gitProxyArgs = @("-c", "http.proxy=http://127.0.0.1:10808", "-c", "https.proxy=http://127.0.0.1:10808")
}
git @gitProxyArgs push -u origin main
if ($LASTEXITCODE -ne 0) { Pop-Location; throw "git push failed with code $LASTEXITCODE" }
Pop-Location
$ErrorActionPreference = $prevEap

# 8. Publish GitHub Release & Attach All 4 Binaries
if ($GhToken) {
    $isPre = [bool]$PreRelease.IsPresent
    $tag = if ($isPre) { "v$VersionName-pre" } else { "v$VersionName" }
    $relTitle = if ($isPre) { "SeyyedVPN v$VersionName Pre-Release (Build $VersionCode)" } else { "SeyyedVPN v$VersionName (Build $VersionCode)" }
    Write-Host ">>> Publishing GitHub Release $tag (PreRelease=$isPre)..."
    $ghHeaders = @{ Authorization = "Bearer $GhToken"; Accept = "application/vnd.github+json"; "User-Agent" = "SeyyedVPN-Publisher" }
    try {
        $relObj = Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/tags/$tag" -Headers $ghHeaders -Method Get
    } catch {
        $relBody = @{
            tag_name   = $tag
            name       = $relTitle
            body       = "### Persian Release Notes (v$VersionName - Build $VersionCode)`n$ChangelogFa`n`n### English Release Notes`n$ChangelogEn"
            draft      = $false
            prerelease = $isPre
        } | ConvertTo-Json
        $relObj = Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases" -Headers $ghHeaders -Method Post -Body ([Text.Encoding]::UTF8.GetBytes($relBody)) -ContentType "application/json; charset=utf-8"
    }
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $ghCurlProxy = @()
    if (Get-NetTCPConnection -LocalPort 15808 -State Listen -ErrorAction SilentlyContinue) {
        $ghCurlProxy = @("-x", "http://127.0.0.1:15808")
    } elseif (Get-NetTCPConnection -LocalPort 10808 -State Listen -ErrorAction SilentlyContinue) {
        $ghCurlProxy = @("-x", "http://127.0.0.1:10808")
    }
    $uploadBase = "https://uploads.github.com/repos/Mowjiii/SeyyedVPN/releases/$($relObj.id)/assets"
    foreach ($assetPath in @($winSetupExe, $winPortExe, $andArm64Apk, $andUnivApk)) {
        $fname = Split-Path $assetPath -Leaf
        foreach ($ex in $relObj.assets) {
            if ($ex.name -eq $fname) {
                Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/assets/$($ex.id)" -Headers $ghHeaders -Method Delete | Out-Null
            }
        }
        $uploadUri = "${uploadBase}?name=${fname}"
        Write-Host "  Uploading GitHub Release asset: $fname..."
        $uploadedOk = $false
        for ($try = 1; $try -le 4; $try++) {
            $curRel = Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/$($relObj.id)" -Headers $ghHeaders -Method Get
            foreach ($ex in $curRel.assets) {
                if ($ex.name -eq $fname) {
                    Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/assets/$($ex.id)" -Headers $ghHeaders -Method Delete | Out-Null
                }
            }
            curl.exe -fsS --http1.1 --retry 3 --retry-all-errors @ghCurlProxy -X POST "$uploadUri" `
              -H "Authorization: Bearer $GhToken" `
              -H "Content-Type: application/octet-stream" `
              --data-binary "@$assetPath" | Out-Null
            if ($LASTEXITCODE -eq 0) { $uploadedOk = $true; break }
            Write-Host "  Retry $try/4 for $fname..."
            Start-Sleep -Seconds 3
        }
        if (-not $uploadedOk) { throw "Failed uploading $fname to GitHub Release" }
    }
    $ErrorActionPreference = $prevEap
}

# 9. Directly Push Live In-App OTA Update to BOTH Windows & Android (Skipped for Pre-Releases!)
if ($PreRelease.IsPresent) {
    Write-Host ">>> SUCCESS: Pre-Release v$VersionName-pre (code $VersionCode) published on GitHub Releases! Live production OTA skipped as requested. <<<" -ForegroundColor Green
} elseif ($GhToken) {
    Write-Host ">>> Dispatching High-Speed Cloud OTA Sync (sync-release-ota.yml) for v$VersionName (code $VersionCode)..."
    $ghHeaders = @{ Authorization = "Bearer $GhToken"; Accept = "application/vnd.github+json"; "User-Agent" = "SeyyedVPN-Publisher" }
    $forceStr = if ($ForceUpdate.IsPresent) { "true" } else { "false" }
    $dispBody = @{
        ref = "main"
        inputs = @{
            version_name = "$VersionName"
            version_code = "$VersionCode"
            changelog_fa = "$ChangelogFa"
            changelog_en = "$ChangelogEn"
            is_force     = "$forceStr"
        }
    } | ConvertTo-Json -Depth 4
    Invoke-RestMethod -Uri "https://api.github.com/repos/Mowjiii/SeyyedVPN/actions/workflows/sync-release-ota.yml/dispatches" `
      -Headers $ghHeaders -Method Post -Body ([Text.Encoding]::UTF8.GetBytes($dispBody)) -ContentType "application/json; charset=utf-8"
    Write-Host ">>> SUCCESS: v$VersionName (code $VersionCode) pushed to GitHub & Cloud Direct OTA Sync dispatched! <<<" -ForegroundColor Green
} elseif ($OtaToken) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $forceStr = if ($ForceUpdate.IsPresent) { "true" } else { "false" }
    $otaCurlRouting = @("--resolve", "api.itcenter.blog:443:91.107.249.188")
    if (Get-NetTCPConnection -LocalPort 15808 -State Listen -ErrorAction SilentlyContinue) {
        $otaCurlRouting = @("-x", "http://127.0.0.1:15808")
    } elseif (Get-NetTCPConnection -LocalPort 10808 -State Listen -ErrorAction SilentlyContinue) {
        $otaCurlRouting = @("-x", "http://127.0.0.1:10808")
    }

    Write-Host ">>> Pushing Direct Live OTA Update to Windows ($OtaUrl)..."
    if ($GhToken) {
        $winGhUrl = "https://github.com/Mowjiii/SeyyedVPN/releases/download/v$VersionName/$(Split-Path $winSetupExe -Leaf)"
        curl.exe -fsS --retry 3 @otaCurlRouting -X POST "$OtaUrl/api/admin/releases" `
          -H "Authorization: Bearer $OtaToken" `
          -F "platform=windows" -F "version_name=$VersionName" -F "version_code=$VersionCode" `
          -F "changelog_fa=$ChangelogFa" -F "changelog_en=$ChangelogEn" -F "is_force=$forceStr" `
          -F "fetch_from_url=$winGhUrl"
    } else {
        curl.exe -fsS --retry 3 @otaCurlRouting -X POST "$OtaUrl/api/admin/releases" `
          -H "Authorization: Bearer $OtaToken" `
          -F "platform=windows" -F "version_name=$VersionName" -F "version_code=$VersionCode" `
          -F "changelog_fa=$ChangelogFa" -F "changelog_en=$ChangelogEn" -F "is_force=$forceStr" `
          -F "binary_file=@$winSetupExe"
    }
    if ($LASTEXITCODE -ne 0) { throw "Windows OTA upload failed" }
    Write-Host ""

    Write-Host ">>> Pushing Direct Live OTA Update to Android ($OtaUrl)..."
    if ($GhToken) {
        $andGhUrl = "https://github.com/Mowjiii/SeyyedVPN/releases/download/v$VersionName/$(Split-Path $andArm64Apk -Leaf)"
        curl.exe -fsS --retry 3 @otaCurlRouting -X POST "$OtaUrl/api/admin/releases" `
          -H "Authorization: Bearer $OtaToken" `
          -F "platform=android" -F "version_name=$VersionName" -F "version_code=$VersionCode" `
          -F "changelog_fa=$ChangelogFa" -F "changelog_en=$ChangelogEn" -F "is_force=$forceStr" `
          -F "fetch_from_url=$andGhUrl"
    } else {
        curl.exe -fsS --retry 3 @otaCurlRouting -X POST "$OtaUrl/api/admin/releases" `
          -H "Authorization: Bearer $OtaToken" `
          -F "platform=android" -F "version_name=$VersionName" -F "version_code=$VersionCode" `
          -F "changelog_fa=$ChangelogFa" -F "changelog_en=$ChangelogEn" -F "is_force=$forceStr" `
          -F "binary_file=@$andArm64Apk"
    }
    if ($LASTEXITCODE -ne 0) { throw "Android OTA upload failed" }
    $ErrorActionPreference = $prevEap
    Write-Host ""
    Write-Host ">>> SUCCESS: v$VersionName (code $VersionCode) is LIVE on GitHub & Direct OTA for Windows and Android! <<<" -ForegroundColor Green
}
