param(
    [string]$Version = "",
    [string]$Notes = "Routine update",
    [string]$Token = "",
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
$GradlePropsPath = Join-Path $RootDir "gradle.properties"
if (-not (Test-Path $GradlePropsPath)) {
    throw "gradle.properties not found at $GradlePropsPath"
}

if ([string]::IsNullOrWhiteSpace($Token)) {
    $Token = if (-not [string]::IsNullOrWhiteSpace($env:GITHUB_TOKEN)) { $env:GITHUB_TOKEN } else { $env:GH_TOKEN }
}
if ([string]::IsNullOrWhiteSpace($Token)) {
    throw "Missing GitHub Personal Access Token. Pass -Token <pat> or set `$env:GITHUB_TOKEN."
}

$propsLines = Get-Content $GradlePropsPath -Encoding UTF8
$curCode = 1
$curName = "1.0.0"
$repo = "cycle123123123/javlib-forum-android"

foreach ($line in $propsLines) {
    if ($line -match '^APP_VERSION_CODE=(\d+)') { $curCode = [int]$Matches[1] }
    elseif ($line -match '^APP_VERSION_NAME=(.+)$') { $curName = $Matches[1].Trim() }
    elseif ($line -match '^GITHUB_REPO=(.+)$') { $repo = $Matches[1].Trim() }
}

if ([string]::IsNullOrWhiteSpace($Version)) {
    $parts = $curName.Split('.')
    if ($parts.Length -eq 3 -and ($parts[2] -match '^\d+$')) {
        $nextPatch = ([int]$parts[2]) + 1
        $Version = "$($parts[0]).$($parts[1]).$nextPatch"
    } else {
        throw "Cannot auto-increment version '$curName'. Pass -Version explicitly."
    }
}

$nextCode = $curCode + 1
$newProps = $propsLines | ForEach-Object {
    if ($_ -match '^APP_VERSION_CODE=') { "APP_VERSION_CODE=$nextCode" }
    elseif ($_ -match '^APP_VERSION_NAME=') { "APP_VERSION_NAME=$Version" }
    else { $_ }
}
Set-Content -Path $GradlePropsPath -Value $newProps -Encoding UTF8

Write-Host "Building $repo v$Version (versionCode=$nextCode)..."
Push-Location $RootDir
try {
    $gradlew = Join-Path $RootDir "gradlew.bat"
    if ($SkipTests) {
        & $gradlew assembleRelease
    } else {
        & $gradlew testDebugUnitTest assembleRelease
    }
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }
} finally {
    Pop-Location
}

$apkPath = Join-Path $RootDir "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apkPath)) {
    throw "Release APK not found at $apkPath"
}

$tagName = "v$Version"
$assetName = "javlib-forum-v$Version.apk"
$headers = @{
    Authorization = "Bearer $Token"
    Accept        = "application/vnd.github+json"
    "User-Agent"  = "JAVLibForum-ReleaseScript"
}

$releaseBody = @{
    tag_name         = $tagName
    target_commitish = "main"
    name             = $tagName
    body             = $Notes
    draft            = $false
    prerelease       = $false
} | ConvertTo-Json -Depth 4

Write-Host "Creating GitHub Release $tagName on $repo..."
$releaseResp = Invoke-RestMethod -Method Post -Uri "https://api.github.com/repos/$repo/releases" -Headers $headers -Body $releaseBody -ContentType "application/json; charset=utf-8"

$uploadUrl = ($releaseResp.upload_url -replace '\{\?.*\}$', '') + "?name=$([uri]::EscapeDataString($assetName))"
Write-Host "Uploading $assetName..."
$uploadHeaders = @{
    Authorization = "Bearer $Token"
    Accept        = "application/vnd.github+json"
    "User-Agent"  = "JAVLibForum-ReleaseScript"
}
$assetResp = Invoke-RestMethod -Method Post -Uri $uploadUrl -Headers $uploadHeaders -InFile $apkPath -ContentType "application/vnd.android.package-archive"

Write-Host "Published: $($releaseResp.html_url)"
Write-Host "Asset URL: $($assetResp.browser_download_url)"
