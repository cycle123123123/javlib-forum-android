<#
.SYNOPSIS
    Safe, reproducible GitHub Release publisher for javlib-forum-android.

.DESCRIPTION
    Publishes an Android APK built from a clean, detached git worktree of a
    verified commit that is already pushed to the target GitHub repository.

    Guarantees:
    - Never modifies the caller's working tree or gradle.properties.
    - Requires an explicit git commit/ref (-Ref) and verifies it exists on the
      target GitHub repository (and is on -TargetBranch, unless -AllowDetachedCommit).
    - Reads APP_VERSION_NAME, APP_VERSION_CODE, and GITHUB_REPO from the pinned
      commit's gradle.properties; rejects tag/version mismatches and rollbacks.
    - Checks remote/local tags and existing releases to avoid overwriting a
      published release or hijacking an existing tag pointing elsewhere.
    - Verifies the built APK using Android SDK apksigner and aapt2:
      * Exact package name, versionName, and versionCode match.
      * Valid signature and exact SHA-256 certificate fingerprint match against
        -ExpectedCertSha256 (or $env:ANDROID_EXPECTED_CERT_SHA256).
      * Refuses Android Debug certificates unless -AllowDebugSigning is given.
    - Uses Draft -> Upload -> Verify -> Publish lifecycle:
      * Creates a draft release (or resumes an explicit matching -ResumeDraftId).
      * Uploads the APK and verifies via re-fetch that the asset belongs to
        that exact draft, has state="uploaded", exact byte size, and matching
        SHA-256 digest (when provided by GitHub).
      * Only then sets draft=false. On any failure, preserves the draft and
        prints exact retry/cleanup steps without mutating published releases.

    Never reads keystore files or prints authentication tokens.

.EXAMPLE
    # Read-only dry-run (no GitHub write API calls):
    .\scripts\publish_release.ps1 -Ref main -ExpectedCertSha256 "<64-hex>" -DryRun

.EXAMPLE
    # Real release (requires $env:GITHUB_TOKEN with repo contents write access):
    $env:GITHUB_TOKEN = "<pat>"
    .\scripts\publish_release.ps1 -Ref "<pushed-commit-sha>" -ExpectedCertSha256 "<64-hex>" -Notes "Release notes"
#>
param(
    [string]$Ref = "",
    [string]$TargetBranch = "",
    [string]$Repo = "",
    [string]$Version = "",
    [int]$VersionCode = 0,
    [int]$PreviousVersionCode = 0,
    [string]$Notes = "",
    [string]$ExpectedCertSha256 = "",
    [string]$Token = "",
    [string]$RemoteName = "origin",
    [string]$SdkBuildToolsDir = "",
    [string]$ApplicationId = "com.javlib.forum",
    [long]$ResumeDraftId = 0,
    [switch]$ReplaceDraftAsset,
    [switch]$Prerelease,
    [switch]$AllowDebugSigning,
    [switch]$AllowDetachedCommit,
    [switch]$SkipTests,
    [switch]$GradleOffline,
    [switch]$ValidateOnly,
    [switch]$DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

# Ensure TLS 1.2 is enabled in Windows PowerShell 5.1.
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
} catch {
    # Ignore if platform enforces its own TLS policy.
}

function Write-Info {
    param([string]$Message)
    Write-Host "[INFO] $Message"
}

function Write-Warn {
    param([string]$Message)
    Write-Warning $Message
}

function Get-RedactedMessage {
    param(
        [string]$Text,
        [string]$Secret
    )
    if ([string]::IsNullOrEmpty($Text)) { return "" }
    $out = $Text
    if (-not [string]::IsNullOrEmpty($Secret)) {
        $out = $out.Replace($Secret, "<REDACTED>")
    }
    return $out
}

function Parse-GitHubRepoFromUrl {
    param([string]$Url)
    if ([string]::IsNullOrWhiteSpace($Url)) { return $null }
    $trimmed = $Url.Trim()
    if ($trimmed -match '^(?:https?://github\.com/|ssh://git@github\.com/|git@github\.com:)([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\.git)?/?$') {
        return $Matches[1]
    }
    return $null
}

function Assert-ValidRepoSlug {
    param([string]$RepoSlug)
    if ([string]::IsNullOrWhiteSpace($RepoSlug) -or $RepoSlug -notmatch '^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$') {
        throw "Invalid GitHub repo slug '$RepoSlug'. Expected 'owner/repo'."
    }
}

function Assert-ValidCommitSha {
    param([string]$Sha)
    if ([string]::IsNullOrWhiteSpace($Sha) -or $Sha -notmatch '^[0-9a-fA-F]{40}$') {
        throw "Expected a full 40-character commit SHA, got '$Sha'."
    }
}

function Normalize-VersionParts {
    param([string]$Ver)
    if ([string]::IsNullOrWhiteSpace($Ver)) { return $null }
    $cleaned = $Ver.Trim() -replace '^[vV]', ''
    $core = ($cleaned -split '[-+]', 2)[0]
    if ([string]::IsNullOrWhiteSpace($core)) { return $null }
    $segs = $core.Split('.')
    $nums = New-Object System.Collections.Generic.List[int]
    foreach ($s in $segs) {
        if ($s -notmatch '^\d+$') { return $null }
        $nums.Add([int]$s)
    }
    return $nums.ToArray()
}

function Assert-ValidVersionName {
    param(
        [string]$Ver,
        [switch]$AllowPrerelease
    )
    if ([string]::IsNullOrWhiteSpace($Ver)) {
        throw "Version name is empty."
    }
    if ($AllowPrerelease) {
        if ($Ver -notmatch '^\d+\.\d+\.\d+(?:\.\d+)?(?:-[0-9A-Za-z]+(?:\.[0-9A-Za-z]+)*)?$') {
            throw "Invalid prerelease version name '$Ver'. Expected X.Y.Z or X.Y.Z-label."
        }
    } else {
        if ($Ver -notmatch '^\d+\.\d+\.\d+(?:\.\d+)?$') {
            throw "Invalid version name '$Ver'. Expected numeric X.Y.Z (or X.Y.Z.W)."
        }
    }
}

function Compare-VersionNames {
    param(
        [string]$Left,
        [string]$Right
    )
    $lParts = Normalize-VersionParts -Ver $Left
    $rParts = Normalize-VersionParts -Ver $Right
    if ($null -eq $lParts -or $null -eq $rParts) {
        throw "Cannot compare invalid versions '$Left' and '$Right'."
    }
    $max = [Math]::Max($lParts.Length, $rParts.Length)
    for ($i = 0; $i -lt $max; $i++) {
        $lv = if ($i -lt $lParts.Length) { $lParts[$i] } else { 0 }
        $rv = if ($i -lt $rParts.Length) { $rParts[$i] } else { 0 }
        if ($lv -ne $rv) {
            if ($lv -gt $rv) { return 1 } else { return -1 }
        }
    }
    $lPre = $Left.Trim() -replace '^[vV]', ''
    $rPre = $Right.Trim() -replace '^[vV]', ''
    $lHasPre = $lPre -match '-'
    $rHasPre = $rPre -match '-'
    if ($lHasPre -and -not $rHasPre) { return -1 }
    if (-not $lHasPre -and $rHasPre) { return 1 }
    if ($lHasPre -and $rHasPre) {
        $lTag = ($lPre -split '-', 2)[1]
        $rTag = ($rPre -split '-', 2)[1]
        return [string]::CompareOrdinal($lTag, $rTag)
    }
    return 0
}

function Parse-PropertiesLines {
    param([string[]]$Lines)
    $map = @{}
    foreach ($line in $Lines) {
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        $trimmed = $line.Trim()
        if ($trimmed.StartsWith('#') -or $trimmed.StartsWith('!')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -lt 1) { continue }
        $key = $trimmed.Substring(0, $idx).Trim()
        $val = $trimmed.Substring($idx + 1).Trim()
        $map[$key] = $val
    }
    return $map
}

function Unescape-JavaPropertyValue {
    param([string]$Value)
    if ($null -eq $Value) { return "" }
    $sb = New-Object System.Text.StringBuilder
    for ($i = 0; $i -lt $Value.Length; $i++) {
        $ch = $Value[$i]
        if ($ch -eq '\' -and ($i + 1) -lt $Value.Length) {
            $next = $Value[$i + 1]
            switch ($next) {
                'n' { [void]$sb.Append("`n") }
                'r' { [void]$sb.Append("`r") }
                't' { [void]$sb.Append("`t") }
                default { [void]$sb.Append($next) }
            }
            $i++
        } else {
            [void]$sb.Append($ch)
        }
    }
    return $sb.ToString()
}

function Parse-CertDigestList {
    param([string]$Raw)
    if ([string]::IsNullOrWhiteSpace($Raw)) { return @() }
    $list = New-Object System.Collections.Generic.List[string]
    foreach ($item in $Raw.Split(',')) {
        $norm = ($item -replace '[:\s-]', '').ToLowerInvariant()
        if ([string]::IsNullOrEmpty($norm)) { continue }
        if ($norm -notmatch '^[0-9a-f]{64}$') {
            throw "Invalid SHA-256 certificate fingerprint '$($item.Trim())'. Expected 64 hex characters."
        }
        if (-not $list.Contains($norm)) {
            $list.Add($norm)
        }
    }
    return @($list.ToArray() | Sort-Object)
}

function Parse-ApkSignerOutput {
    param([string[]]$Lines)
    $digests = New-Object System.Collections.Generic.List[string]
    $dns = New-Object System.Collections.Generic.List[string]
    $verified = $false
    foreach ($line in $Lines) {
        if ($line -match '^\s*Verifies\s*$') {
            $verified = $true
        } elseif ($line -match 'Signer\s+#\d+\s+certificate\s+SHA-256\s+digest:\s*([0-9a-fA-F:]+)') {
            $d = ($Matches[1] -replace ':', '').ToLowerInvariant()
            if (-not $digests.Contains($d)) {
                $digests.Add($d)
            }
        } elseif ($line -match 'Signer\s+#\d+\s+certificate\s+DN:\s*(.+)$') {
            $dns.Add($Matches[1].Trim())
        }
    }
    return [pscustomobject]@{
        Verified   = $verified
        Sha256List = @($digests.ToArray() | Sort-Object)
        SignerDns  = @($dns.ToArray())
    }
}

function Parse-Aapt2Badging {
    param([string[]]$Lines)
    foreach ($line in $Lines) {
        if ($line -match "^package:\s+name='([^']+)'\s+versionCode='(\d+)'\s+versionName='([^']*)'") {
            return [pscustomobject]@{
                PackageName = $Matches[1]
                VersionCode = [int]$Matches[2]
                VersionName = $Matches[3]
            }
        }
    }
    return $null
}

function Resolve-SdkBuildToolsDir {
    param(
        [string]$ExplicitDir,
        [string]$RepoRoot
    )
    if (-not [string]::IsNullOrWhiteSpace($ExplicitDir)) {
        if (-not (Test-Path $ExplicitDir)) {
            throw "Specified -SdkBuildToolsDir not found: $ExplicitDir"
        }
        return (Resolve-Path $ExplicitDir).Path
    }
    $sdkRoot = $env:ANDROID_HOME
    if ([string]::IsNullOrWhiteSpace($sdkRoot)) { $sdkRoot = $env:ANDROID_SDK_ROOT }
    if ([string]::IsNullOrWhiteSpace($sdkRoot)) {
        $localPropsPath = Join-Path $RepoRoot "local.properties"
        if (Test-Path $localPropsPath) {
            $lp = Parse-PropertiesLines -Lines (Get-Content -Path $localPropsPath -Encoding UTF8)
            if ($lp.ContainsKey("sdk.dir")) {
                $sdkRoot = Unescape-JavaPropertyValue -Value $lp["sdk.dir"]
            }
        }
    }
    if ([string]::IsNullOrWhiteSpace($sdkRoot) -or -not (Test-Path $sdkRoot)) {
        throw "Android SDK directory not found. Set ANDROID_HOME, configure local.properties sdk.dir, or pass -SdkBuildToolsDir."
    }
    $btRoot = Join-Path $sdkRoot "build-tools"
    if (-not (Test-Path $btRoot)) {
        throw "Android SDK build-tools directory not found at $btRoot"
    }
    $candidates = Get-ChildItem -Path $btRoot -Directory | Sort-Object {
        $parts = $_.Name -split '\.'
        $major = if ($parts.Length -ge 1 -and $parts[0] -match '^\d+$') { [int]$parts[0] } else { 0 }
        $minor = if ($parts.Length -ge 2 -and $parts[1] -match '^\d+$') { [int]$parts[1] } else { 0 }
        $patch = if ($parts.Length -ge 3 -and $parts[2] -match '^\d+$') { [int]$parts[2] } else { 0 }
        "{0:D6}.{1:D6}.{2:D6}" -f $major, $minor, $patch
    } -Descending
    foreach ($dir in $candidates) {
        $signer = Join-Path $dir.FullName "apksigner.bat"
        $aapt2 = Join-Path $dir.FullName "aapt2.exe"
        if ((Test-Path $signer) -and (Test-Path $aapt2)) {
            return $dir.FullName
        }
    }
    throw "No build-tools version with both apksigner.bat and aapt2.exe found under $btRoot"
}

function Get-SdkRootForGradle {
    param(
        [string]$BuildToolsDir,
        [string]$RepoRoot
    )
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME) -and (Test-Path $env:ANDROID_HOME)) {
        return $env:ANDROID_HOME
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT) -and (Test-Path $env:ANDROID_SDK_ROOT)) {
        return $env:ANDROID_SDK_ROOT
    }
    $localPropsPath = Join-Path $RepoRoot "local.properties"
    if (Test-Path $localPropsPath) {
        $lp = Parse-PropertiesLines -Lines (Get-Content -Path $localPropsPath -Encoding UTF8)
        if ($lp.ContainsKey("sdk.dir")) {
            $candidate = Unescape-JavaPropertyValue -Value $lp["sdk.dir"]
            if (-not [string]::IsNullOrWhiteSpace($candidate) -and (Test-Path $candidate)) {
                return $candidate
            }
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($BuildToolsDir)) {
        $parent1 = Split-Path -Parent $BuildToolsDir
        if (-not [string]::IsNullOrWhiteSpace($parent1) -and (Split-Path -Leaf $parent1) -eq "build-tools") {
            return (Split-Path -Parent $parent1)
        }
    }
    return $null
}

function Invoke-DefaultGit {
    param(
        [string]$WorkingDirectory,
        [string[]]$GitArgs
    )
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    Push-Location $WorkingDirectory
    try {
        $output = @(& git @GitArgs 2>&1 | ForEach-Object { "$_" })
        $exitCode = $LASTEXITCODE
    } finally {
        Pop-Location
        $ErrorActionPreference = $prevEap
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        Output   = $output
    }
}

function Invoke-DefaultTool {
    param(
        [string]$Executable,
        [string[]]$ToolArgs,
        [string]$WorkingDirectory = ""
    )
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    if (-not [string]::IsNullOrWhiteSpace($WorkingDirectory)) {
        Push-Location $WorkingDirectory
    }
    try {
        $output = @(& $Executable @ToolArgs 2>&1 | ForEach-Object { "$_" })
        $exitCode = $LASTEXITCODE
    } finally {
        if (-not [string]::IsNullOrWhiteSpace($WorkingDirectory)) {
            Pop-Location
        }
        $ErrorActionPreference = $prevEap
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        Output   = $output
    }
}

function Parse-NextLinkUrl {
    param($LinkHeader)
    if ($null -eq $LinkHeader) { return $null }
    $combined = if ($LinkHeader -is [array]) { $LinkHeader -join ", " } else { [string]$LinkHeader }
    foreach ($part in $combined.Split(',')) {
        if ($part -match '<([^>]+)>\s*;\s*rel="next"') {
            return $Matches[1]
        }
    }
    return $null
}

function Invoke-DefaultGitHubApi {
    param(
        [string]$Method,
        [string]$Uri,
        [string]$Token,
        [object]$Body = $null,
        [string]$InFile = "",
        [string]$ContentType = "application/json; charset=utf-8"
    )
    $headers = @{
        Accept       = "application/vnd.github+json"
        "User-Agent" = "JAVLibForum-ReleaseScript"
    }
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $headers["Authorization"] = "Bearer $Token"
    }

    $params = @{
        Method          = $Method
        Uri             = $Uri
        Headers         = $headers
        UseBasicParsing = $true
        TimeoutSec      = 120
    }
    if (-not [string]::IsNullOrWhiteSpace($InFile)) {
        $params["InFile"] = $InFile
        $params["ContentType"] = $ContentType
    } elseif ($null -ne $Body) {
        $json = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Depth 6 }
        $params["Body"] = [System.Text.Encoding]::UTF8.GetBytes($json)
        $params["ContentType"] = $ContentType
    }

    try {
        $resp = Invoke-WebRequest @params
        $data = $null
        if (-not [string]::IsNullOrWhiteSpace($resp.Content)) {
            $data = $resp.Content | ConvertFrom-Json
        }
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            Data       = $data
            NextUrl    = Parse-NextLinkUrl -LinkHeader $resp.Headers["Link"]
            ErrorText  = ""
        }
    } catch {
        $status = 0
        $errBody = ""
        if ($null -ne $_.Exception -and $null -ne $_.Exception.PSObject.Properties["Response"] -and $null -ne $_.Exception.Response) {
            $httpResp = $_.Exception.Response
            try { $status = [int]$httpResp.StatusCode } catch { $status = 0 }
            try {
                $stream = $httpResp.GetResponseStream()
                if ($null -ne $stream) {
                    $reader = New-Object System.IO.StreamReader($stream)
                    $errBody = $reader.ReadToEnd()
                    $reader.Close()
                }
            } catch {
                $errBody = ""
            }
        }
        $safeMsg = Get-RedactedMessage -Text ($_.Exception.Message) -Secret $Token
        $safeBody = Get-RedactedMessage -Text $errBody -Secret $Token
        $combined = if ([string]::IsNullOrWhiteSpace($safeBody)) { $safeMsg } else { "$safeMsg | $safeBody" }
        return [pscustomobject]@{
            StatusCode = $status
            Data       = $null
            NextUrl    = $null
            ErrorText  = $combined
        }
    }
}

function Get-AllReleases {
    param(
        [string]$RepoSlug,
        [string]$Token,
        [scriptblock]$ApiInvoker
    )
    $all = New-Object System.Collections.Generic.List[object]
    $url = "https://api.github.com/repos/$RepoSlug/releases?per_page=100"
    $pages = 0
    while (-not [string]::IsNullOrWhiteSpace($url)) {
        $pages++
        if ($pages -gt 50) {
            throw "Aborting release pagination after 50 pages for $RepoSlug."
        }
        $resp = & $ApiInvoker -Method "GET" -Uri $url -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
        if ($resp.StatusCode -eq 404) {
            throw "Repository '$RepoSlug' not found or inaccessible (HTTP 404): $($resp.ErrorText)"
        }
        if ($resp.StatusCode -lt 200 -or $resp.StatusCode -ge 300) {
            throw "Failed to list releases for '$RepoSlug' (HTTP $($resp.StatusCode)): $($resp.ErrorText)"
        }
        if ($null -ne $resp.Data) {
            foreach ($item in @($resp.Data)) {
                $all.Add($item)
            }
        }
        $url = $resp.NextUrl
    }
    return $all.ToArray()
}

function Resolve-RemoteTagCommitSha {
    param(
        [string]$RepoSlug,
        [string]$TagName,
        [string]$Token,
        [scriptblock]$ApiInvoker
    )
    $escapedTag = [uri]::EscapeDataString($TagName)
    $refUri = "https://api.github.com/repos/$RepoSlug/git/ref/tags/$escapedTag"
    $resp = & $ApiInvoker -Method "GET" -Uri $refUri -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
    if ($resp.StatusCode -eq 404 -or $resp.StatusCode -eq 409) {
        return $null
    }
    if ($resp.StatusCode -lt 200 -or $resp.StatusCode -ge 300) {
        throw "Failed to check remote tag '$TagName' (HTTP $($resp.StatusCode)): $($resp.ErrorText)"
    }
    $obj = $resp.Data.object
    $depth = 0
    while ($null -ne $obj -and $obj.type -eq "tag") {
        $depth++
        if ($depth -gt 10) {
            throw "Tag '$TagName' dereference depth exceeded 10."
        }
        $tagResp = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$RepoSlug/git/tags/$($obj.sha)" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
        if ($tagResp.StatusCode -lt 200 -or $tagResp.StatusCode -ge 300) {
            throw "Failed to dereference annotated tag '$TagName' (HTTP $($tagResp.StatusCode)): $($tagResp.ErrorText)"
        }
        $obj = $tagResp.Data.object
    }
    if ($null -eq $obj -or $obj.type -ne "commit" -or [string]::IsNullOrWhiteSpace($obj.sha)) {
        throw "Remote tag '$TagName' does not resolve to a commit object."
    }
    return ([string]$obj.sha).ToLowerInvariant()
}

function Assert-ApkMatchesExpectations {
    param(
        [string]$ApkPath,
        [string]$ExpectedPackageName,
        [string]$ExpectedVersionName,
        [int]$ExpectedVersionCode,
        [string[]]$ExpectedCerts,
        [string]$BuildToolsDir,
        [switch]$AllowDebugSigning,
        [scriptblock]$ToolInvoker
    )
    if (-not (Test-Path $ApkPath)) {
        throw "Release APK not found at $ApkPath"
    }
    $fileItem = Get-Item -Path $ApkPath
    if ($fileItem.Length -le 0) {
        throw "Release APK is empty: $ApkPath"
    }

    $apksigner = Join-Path $BuildToolsDir "apksigner.bat"
    $aapt2 = Join-Path $BuildToolsDir "aapt2.exe"

    $sigRes = & $ToolInvoker -Executable $apksigner -ToolArgs @("verify", "--print-certs", "--verbose", $ApkPath) -WorkingDirectory ""
    if ($sigRes.ExitCode -ne 0) {
        throw "apksigner verification failed (exit $($sigRes.ExitCode)): $($sigRes.Output -join ' ')"
    }
    $parsedSig = Parse-ApkSignerOutput -Lines $sigRes.Output
    if (-not $parsedSig.Verified) {
        throw "apksigner did not confirm APK signature verification."
    }
    if ($parsedSig.Sha256List.Count -eq 0) {
        throw "No signing certificate SHA-256 digest found in apksigner output."
    }

    $isDebugCert = $false
    foreach ($dn in $parsedSig.SignerDns) {
        if ($dn -match 'CN\s*=\s*Android Debug') {
            $isDebugCert = $true
        }
    }
    if ($isDebugCert -and -not $AllowDebugSigning) {
        throw "Built APK is signed with an Android Debug certificate ($($parsedSig.SignerDns -join '; ')). Refusing to publish. Configure a release keystore, or pass -AllowDebugSigning only when intentionally preserving compatibility with an existing debug-signed distribution."
    }
    if ($isDebugCert -and $AllowDebugSigning) {
        Write-Warn "APK is signed with Android Debug certificate; proceeding ONLY because -AllowDebugSigning and matching -ExpectedCertSha256 were supplied."
    }

    $expectedSorted = @($ExpectedCerts | Sort-Object)
    $actualSorted = @($parsedSig.Sha256List | Sort-Object)
    if (($expectedSorted -join ",") -ne ($actualSorted -join ",")) {
        throw "APK certificate SHA-256 mismatch. Expected: [$($expectedSorted -join ', ')], Actual: [$($actualSorted -join ', ')]. Refusing to publish."
    }

    $badgingRes = & $ToolInvoker -Executable $aapt2 -ToolArgs @("dump", "badging", $ApkPath) -WorkingDirectory ""
    if ($badgingRes.ExitCode -ne 0) {
        throw "aapt2 dump badging failed (exit $($badgingRes.ExitCode)): $($badgingRes.Output -join ' ')"
    }
    $badging = Parse-Aapt2Badging -Lines $badgingRes.Output
    if ($null -eq $badging) {
        throw "Failed to parse package metadata from aapt2 dump badging output."
    }
    if ($badging.PackageName -ne $ExpectedPackageName) {
        throw "APK packageName mismatch. Expected '$ExpectedPackageName', Actual '$($badging.PackageName)'."
    }
    if ($badging.VersionName -ne $ExpectedVersionName) {
        throw "APK versionName mismatch. Expected '$ExpectedVersionName', Actual '$($badging.VersionName)'."
    }
    if ($badging.VersionCode -ne $ExpectedVersionCode) {
        throw "APK versionCode mismatch. Expected $ExpectedVersionCode, Actual $($badging.VersionCode)."
    }

    $apkHash = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash.ToLowerInvariant()
    return [pscustomobject]@{
        ApkPath     = $ApkPath
        SizeBytes   = [long]$fileItem.Length
        Sha256      = $apkHash
        CertSha256  = $actualSorted
        SignerDns   = $parsedSig.SignerDns
        PackageName = $badging.PackageName
        VersionName = $badging.VersionName
        VersionCode = $badging.VersionCode
    }
}

function Write-DraftFailureGuidance {
    param(
        [string]$RepoSlug,
        [long]$DraftId,
        [string]$DraftUrl,
        [long]$PartialAssetId,
        [string]$AssetName,
        [string]$CommitSha,
        [string]$Reason
    )
    Write-Host ""
    Write-Host "================ RELEASE ABORTED (DRAFT PRESERVED) ================"
    Write-Host "Reason: $Reason"
    Write-Host "Draft Release ID: $DraftId"
    if (-not [string]::IsNullOrWhiteSpace($DraftUrl)) {
        Write-Host "Draft URL: $DraftUrl"
    }
    Write-Host "Existing published releases were NOT modified."
    if ($PartialAssetId -gt 0) {
        Write-Host "Asset ID ($AssetName): $PartialAssetId"
        Write-Host "To remove only this asset before retry (or pass -ReplaceDraftAsset):"
        Write-Host "  DELETE https://api.github.com/repos/$RepoSlug/releases/assets/$PartialAssetId"
    }
    Write-Host "To retry attaching/verifying/publishing this draft:"
    Write-Host "  .\scripts\publish_release.ps1 -Ref $CommitSha -ResumeDraftId $DraftId -ExpectedCertSha256 <sha256> ..."
    Write-Host "To discard this draft manually:"
    Write-Host "  DELETE https://api.github.com/repos/$RepoSlug/releases/$DraftId"
    Write-Host "==================================================================="
}

function Invoke-PublishRelease {
    param(
        [string]$RootDir,
        [string]$Ref,
        [string]$TargetBranch = "",
        [string]$Repo = "",
        [string]$Version = "",
        [int]$VersionCode = 0,
        [int]$PreviousVersionCode = 0,
        [string]$Notes = "",
        [string]$ExpectedCertSha256 = "",
        [string]$Token = "",
        [string]$RemoteName = "origin",
        [string]$SdkBuildToolsDir = "",
        [string]$ApplicationId = "com.javlib.forum",
        [long]$ResumeDraftId = 0,
        [switch]$ReplaceDraftAsset,
        [switch]$Prerelease,
        [switch]$AllowDebugSigning,
        [switch]$AllowDetachedCommit,
        [switch]$SkipTests,
        [switch]$GradleOffline,
        [switch]$ValidateOnly,
        [switch]$DryRun,
        [scriptblock]$GitInvoker = ${function:Invoke-DefaultGit},
        [scriptblock]$ToolInvoker = ${function:Invoke-DefaultTool},
        [scriptblock]$ApiInvoker = ${function:Invoke-DefaultGitHubApi}
    )

    if ([string]::IsNullOrWhiteSpace($Ref)) {
        throw "Missing required -Ref (explicit git commit SHA, tag, or branch that is already pushed to GitHub)."
    }

    if ([string]::IsNullOrWhiteSpace($Token)) {
        $Token = if (-not [string]::IsNullOrWhiteSpace($env:GITHUB_TOKEN)) { $env:GITHUB_TOKEN } else { $env:GH_TOKEN }
    }
    $isReadOnlyMode = ($ValidateOnly -or $DryRun)
    if (-not $isReadOnlyMode -and [string]::IsNullOrWhiteSpace($Token)) {
        throw "Missing GitHub token for release publishing. Set `$env:GITHUB_TOKEN (recommended) or `$env:GH_TOKEN."
    }

    if ([string]::IsNullOrWhiteSpace($ExpectedCertSha256)) {
        $ExpectedCertSha256 = $env:ANDROID_EXPECTED_CERT_SHA256
    }
    $expectedCerts = @()
    if (-not $ValidateOnly) {
        $expectedCerts = @(Parse-CertDigestList -Raw $ExpectedCertSha256)
        if ($expectedCerts.Count -eq 0) {
            throw "Missing required -ExpectedCertSha256 (or `$env:ANDROID_EXPECTED_CERT_SHA256). Provide the expected APK signing certificate SHA-256 fingerprint(s) to prevent accidental signing mismatch."
        }
    } elseif (-not [string]::IsNullOrWhiteSpace($ExpectedCertSha256)) {
        $expectedCerts = @(Parse-CertDigestList -Raw $ExpectedCertSha256)
    }

    # Check caller working tree status (informational only; we NEVER mutate it).
    $dirtyRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("status", "--porcelain")
    if ($dirtyRes.ExitCode -ne 0) {
        throw "Failed to inspect git working tree status: $($dirtyRes.Output -join ' ')"
    }
    $dirtyLines = @($dirtyRes.Output | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($dirtyLines.Count -gt 0) {
        Write-Warn "Current working tree has $($dirtyLines.Count) modified/untracked item(s). They will be preserved untouched and EXCLUDED from this release build."
    }

    # Resolve -Ref to an exact 40-char commit SHA locally.
    $revRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("rev-parse", "--verify", "$Ref^{commit}")
    if ($revRes.ExitCode -ne 0 -or @($revRes.Output).Count -eq 0) {
        throw "Cannot resolve -Ref '$Ref' to a local git commit: $($revRes.Output -join ' ')"
    }
    $commitSha = ([string]@($revRes.Output)[0]).Trim().ToLowerInvariant()
    Assert-ValidCommitSha -Sha $commitSha
    Write-Info "Pinned source commit: $commitSha (from -Ref '$Ref')"

    # Read version & repo metadata directly from the pinned commit (never from dirty working tree).
    $propsRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("show", "${commitSha}:gradle.properties")
    if ($propsRes.ExitCode -ne 0) {
        throw "Failed to read gradle.properties from commit $commitSha`: $($propsRes.Output -join ' ')"
    }
    $commitProps = Parse-PropertiesLines -Lines $propsRes.Output
    $commitVersionCode = 0
    if ($commitProps.ContainsKey("APP_VERSION_CODE") -and $commitProps["APP_VERSION_CODE"] -match '^\d+$') {
        $commitVersionCode = [int]$commitProps["APP_VERSION_CODE"]
    }
    $commitVersionName = if ($commitProps.ContainsKey("APP_VERSION_NAME")) { $commitProps["APP_VERSION_NAME"].Trim() } else { "" }
    $commitRepo = if ($commitProps.ContainsKey("GITHUB_REPO")) { $commitProps["GITHUB_REPO"].Trim() } else { "" }

    if ($commitVersionCode -le 0 -or [string]::IsNullOrWhiteSpace($commitVersionName)) {
        throw "Commit $commitSha gradle.properties must define valid APP_VERSION_CODE and APP_VERSION_NAME."
    }

    $targetRepo = if (-not [string]::IsNullOrWhiteSpace($Repo)) { $Repo.Trim() } else { $commitRepo }
    Assert-ValidRepoSlug -RepoSlug $targetRepo

    # Validate remote URL matches targetRepo.
    $remoteRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("remote", "get-url", $RemoteName)
    if ($remoteRes.ExitCode -ne 0 -or @($remoteRes.Output).Count -eq 0) {
        throw "Git remote '$RemoteName' not found: $($remoteRes.Output -join ' ')"
    }
    $remoteUrl = ([string]@($remoteRes.Output)[0]).Trim()
    $remoteRepo = Parse-GitHubRepoFromUrl -Url $remoteUrl
    if ($null -eq $remoteRepo) {
        throw "Git remote '$RemoteName' URL '$remoteUrl' is not a recognized GitHub repository URL."
    }
    if ($remoteRepo.ToLowerInvariant() -ne $targetRepo.ToLowerInvariant()) {
        throw "Target repo '$targetRepo' does not match git remote '$RemoteName' ('$remoteRepo')."
    }

    # Resolve versionName and versionCode with strict rollback / consistency checks.
    $resolvedVersion = if (-not [string]::IsNullOrWhiteSpace($Version)) { $Version.Trim() -replace '^[vV]', '' } else { $commitVersionName }
    Assert-ValidVersionName -Ver $resolvedVersion -AllowPrerelease:$Prerelease

    $versionNameOverridden = ($resolvedVersion -ne $commitVersionName)
    if ($VersionCode -gt 0) {
        $resolvedVersionCode = $VersionCode
    } else {
        if ($versionNameOverridden) {
            throw "Version override (-Version '$resolvedVersion') differs from commit $commitSha APP_VERSION_NAME ('$commitVersionName'). You must also pass an explicit -VersionCode (> $commitVersionCode) so versionName and versionCode stay reproducibly aligned."
        }
        $resolvedVersionCode = $commitVersionCode
    }

    if ($resolvedVersionCode -lt $commitVersionCode) {
        throw "Rollback blocked: requested versionCode ($resolvedVersionCode) is lower than commit $commitSha APP_VERSION_CODE ($commitVersionCode)."
    }
    if ($versionNameOverridden) {
        if ((Compare-VersionNames -Left $resolvedVersion -Right $commitVersionName) -lt 0) {
            throw "Rollback blocked: requested version '$resolvedVersion' is lower than commit $commitSha APP_VERSION_NAME ('$commitVersionName')."
        }
        if ($resolvedVersionCode -le $commitVersionCode) {
            throw "Version override blocked: when bumping versionName from '$commitVersionName' to '$resolvedVersion', -VersionCode must be strictly greater than commit APP_VERSION_CODE ($commitVersionCode)."
        }
    }
    if ($PreviousVersionCode -gt 0 -and $resolvedVersionCode -le $PreviousVersionCode) {
        throw "Rollback blocked: versionCode ($resolvedVersionCode) must be strictly greater than -PreviousVersionCode ($PreviousVersionCode)."
    }

    $tagName = "v$resolvedVersion"
    $assetName = "javlib-forum-v$resolvedVersion.apk"
    $releaseNotes = if (-not [string]::IsNullOrWhiteSpace($Notes)) { $Notes } else { "Release $tagName (commit $($commitSha.Substring(0, 7)))" }

    Write-Info "Target repo: $targetRepo | Tag: $tagName | Version: $resolvedVersion (versionCode=$resolvedVersionCode)"

    # Verify local tag (if present) points to the exact same commit.
    $localTagRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("rev-parse", "--verify", "--quiet", "refs/tags/$tagName^{commit}")
    if ($localTagRes.ExitCode -eq 0 -and @($localTagRes.Output).Count -gt 0) {
        $localTagSha = ([string]@($localTagRes.Output)[0]).Trim().ToLowerInvariant()
        if ($localTagSha -ne $commitSha) {
            throw "Local tag '$tagName' already exists and points to $localTagSha, not pinned commit $commitSha."
        }
        Write-Info "Local tag '$tagName' already points to $commitSha."
    }

    # Verify repository metadata and that the commit is ACTUALLY pushed to GitHub.
    $repoResp = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$targetRepo" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
    if ($repoResp.StatusCode -lt 200 -or $repoResp.StatusCode -ge 300) {
        throw "Failed to access GitHub repo '$targetRepo' (HTTP $($repoResp.StatusCode)): $($repoResp.ErrorText)"
    }
    $defaultBranch = if (-not [string]::IsNullOrWhiteSpace($TargetBranch)) { $TargetBranch.Trim() } else { [string]$repoResp.Data.default_branch }
    if ([string]::IsNullOrWhiteSpace($defaultBranch)) { $defaultBranch = "main" }

    $commitResp = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$targetRepo/commits/$commitSha" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
    if ($commitResp.StatusCode -lt 200 -or $commitResp.StatusCode -ge 300) {
        throw "Commit $commitSha is NOT available on GitHub repo '$targetRepo' (HTTP $($commitResp.StatusCode)). Push the commit first. Detail: $($commitResp.ErrorText)"
    }
    $remoteCommitSha = ([string]$commitResp.Data.sha).ToLowerInvariant()
    if ($remoteCommitSha -ne $commitSha) {
        throw "GitHub commit mismatch: requested $commitSha, server returned $remoteCommitSha."
    }
    Write-Info "Confirmed commit $commitSha exists on GitHub repo '$targetRepo'."

    if (-not $AllowDetachedCommit) {
        $compareUri = "https://api.github.com/repos/$targetRepo/compare/${commitSha}...$([uri]::EscapeDataString($defaultBranch))"
        $compareResp = & $ApiInvoker -Method "GET" -Uri $compareUri -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
        if ($compareResp.StatusCode -lt 200 -or $compareResp.StatusCode -ge 300) {
            throw "Failed to verify commit $commitSha is reachable from remote branch '$defaultBranch' (HTTP $($compareResp.StatusCode)): $($compareResp.ErrorText)"
        }
        $cmpStatus = [string]$compareResp.Data.status
        if ($cmpStatus -notin @("identical", "ahead")) {
            throw "Commit $commitSha is not an ancestor of remote branch '$defaultBranch' (compare status='$cmpStatus'). Push it to '$defaultBranch', specify -TargetBranch, or pass -AllowDetachedCommit."
        }
        Write-Info "Confirmed commit $commitSha is on remote branch '$defaultBranch' (status=$cmpStatus)."
    }

    # Check remote tag ownership.
    $remoteTagSha = Resolve-RemoteTagCommitSha -RepoSlug $targetRepo -TagName $tagName -Token $Token -ApiInvoker $ApiInvoker
    if ($null -ne $remoteTagSha) {
        if ($remoteTagSha -ne $commitSha) {
            throw "Remote tag conflict: tag '$tagName' already exists on '$targetRepo' pointing to $remoteTagSha, not $commitSha."
        }
        Write-Info "Remote tag '$tagName' already exists and points to pinned commit $commitSha."
    } else {
        Write-Info "Remote tag '$tagName' does not exist yet (will be created on publish)."
    }

    # Check existing releases for conflicts and rollback protection.
    if ([string]::IsNullOrWhiteSpace($Token)) {
        Write-Warn "No GitHub token provided in read-only mode; draft releases will not be visible in the release listing."
    }
    $existingReleases = @(Get-AllReleases -RepoSlug $targetRepo -Token $Token -ApiInvoker $ApiInvoker)
    $existingDraft = $null
    $highestPublishedTag = $null
    $highestPublishedVer = $null

    foreach ($rel in $existingReleases) {
        $relTag = [string]$rel.tag_name
        $isDraft = [bool]$rel.draft
        $relId = [long]$rel.id
        if ($isDraft) {
            if ($relTag -eq $tagName) {
                $existingDraft = $rel
            }
            continue
        }
        if ($relTag -eq $tagName) {
            throw "Published release conflict: '$tagName' is already published (id=$relId, url=$($rel.html_url)). Refusing to modify an existing published release."
        }
        if (-not [bool]$rel.prerelease -and $null -ne (Normalize-VersionParts -Ver $relTag)) {
            $relVer = ($relTag -replace '^[vV]', '')
            if ($null -eq $highestPublishedVer -or (Compare-VersionNames -Left $relVer -Right $highestPublishedVer) -gt 0) {
                $highestPublishedVer = $relVer
                $highestPublishedTag = $relTag
            }
        }
    }

    if ($null -ne $highestPublishedVer) {
        if ((Compare-VersionNames -Left $resolvedVersion -Right $highestPublishedVer) -le 0) {
            throw "Version rollback/duplicate blocked: requested version '$resolvedVersion' must be strictly newer than highest published release '$highestPublishedTag' ($highestPublishedVer)."
        }
        Write-Info "Version check passed: $resolvedVersion > $highestPublishedVer (latest published: $highestPublishedTag)."
    } else {
        Write-Info "No existing published non-prerelease releases found on '$targetRepo'."
    }

    if ($ResumeDraftId -gt 0) {
        $resumeResp = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$targetRepo/releases/$ResumeDraftId" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
        if ($resumeResp.StatusCode -lt 200 -or $resumeResp.StatusCode -ge 300) {
            throw "Failed to fetch draft release id=$ResumeDraftId (HTTP $($resumeResp.StatusCode)): $($resumeResp.ErrorText)"
        }
        $resumeRel = $resumeResp.Data
        if (-not [bool]$resumeRel.draft) {
            throw "Release id=$ResumeDraftId is already published (not a draft). Refusing to modify it."
        }
        if ([string]$resumeRel.tag_name -ne $tagName) {
            throw "Draft release id=$ResumeDraftId tag '$($resumeRel.tag_name)' does not match expected '$tagName'."
        }
        $draftTarget = ([string]$resumeRel.target_commitish).ToLowerInvariant()
        if ($draftTarget -ne $commitSha) {
            throw "Draft release id=$ResumeDraftId target_commitish '$draftTarget' does not match pinned commit '$commitSha'."
        }
        $existingDraft = $resumeRel
        Write-Info "Validated matching draft release id=$ResumeDraftId for resume."
    } elseif ($null -ne $existingDraft) {
        throw "Draft release conflict: draft id=$($existingDraft.id) already exists for tag '$tagName' (target=$($existingDraft.target_commitish), url=$($existingDraft.html_url)). Pass -ResumeDraftId $($existingDraft.id) to resume it, or delete it manually before retrying."
    }

    if ($ValidateOnly) {
        Write-Info "Validation succeeded (ValidateOnly mode: no build, no GitHub write API calls)."
        return [pscustomobject]@{
            Mode        = "ValidateOnly"
            Repo        = $targetRepo
            CommitSha   = $commitSha
            TagName     = $tagName
            VersionName = $resolvedVersion
            VersionCode = $resolvedVersionCode
            AssetName   = $assetName
        }
    }

    # Resolve SDK build-tools for apksigner and aapt2.
    $buildToolsDir = Resolve-SdkBuildToolsDir -ExplicitDir $SdkBuildToolsDir -RepoRoot $RootDir
    $sdkRootForGradle = Get-SdkRootForGradle -BuildToolsDir $buildToolsDir -RepoRoot $RootDir

    # Build from a clean detached git worktree so the caller's working tree and gradle.properties stay untouched.
    $worktreeDir = Join-Path ([System.IO.Path]::GetTempPath()) ("javlib-release-" + $commitSha.Substring(0, 8) + "-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
    $prevAndroidHome = $env:ANDROID_HOME
    $prevAndroidSdkRoot = $env:ANDROID_SDK_ROOT
    $apkInfo = $null
    $worktreeAdded = $false

    try {
        Write-Info "Creating clean detached worktree at $worktreeDir for $commitSha..."
        $wtAdd = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("worktree", "add", "--detach", $worktreeDir, $commitSha)
        if ($wtAdd.ExitCode -ne 0) {
            throw "Failed to create detached git worktree: $($wtAdd.Output -join ' ')"
        }
        $worktreeAdded = $true

        $wtStatus = & $GitInvoker -WorkingDirectory $worktreeDir -GitArgs @("status", "--porcelain")
        if ($wtStatus.ExitCode -ne 0 -or (@($wtStatus.Output | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }).Count -gt 0)) {
            throw "Detached worktree is not clean before build."
        }

        if (-not [string]::IsNullOrWhiteSpace($sdkRootForGradle)) {
            $env:ANDROID_HOME = $sdkRootForGradle
            $env:ANDROID_SDK_ROOT = $sdkRootForGradle
        }

        $gradleArgs = New-Object System.Collections.Generic.List[string]
        if ($GradleOffline) { $gradleArgs.Add("--offline") }
        if (-not $SkipTests) { $gradleArgs.Add("testDebugUnitTest") }
        $gradleArgs.Add("assembleRelease")
        $gradleArgs.Add("-PAPP_VERSION_NAME=$resolvedVersion")
        $gradleArgs.Add("-PAPP_VERSION_CODE=$resolvedVersionCode")
        $gradleArgs.Add("-PGITHUB_REPO=$targetRepo")

        $gradlew = Join-Path $worktreeDir "gradlew.bat"
        Write-Info "Building in clean worktree: gradlew.bat $($gradleArgs -join ' ')"
        $buildRes = & $ToolInvoker -Executable $gradlew -ToolArgs $gradleArgs.ToArray() -WorkingDirectory $worktreeDir
        if ($buildRes.ExitCode -ne 0) {
            throw "Gradle build failed in clean worktree (exit $($buildRes.ExitCode))."
        }

        $apkPath = Join-Path $worktreeDir "app\build\outputs\apk\release\app-release.apk"
        $apkInfo = Assert-ApkMatchesExpectations `
            -ApkPath $apkPath `
            -ExpectedPackageName $ApplicationId `
            -ExpectedVersionName $resolvedVersion `
            -ExpectedVersionCode $resolvedVersionCode `
            -ExpectedCerts $expectedCerts `
            -BuildToolsDir $buildToolsDir `
            -AllowDebugSigning:$AllowDebugSigning `
            -ToolInvoker $ToolInvoker

        Write-Info "APK verified: package=$($apkInfo.PackageName) versionName=$($apkInfo.VersionName) versionCode=$($apkInfo.VersionCode) size=$($apkInfo.SizeBytes) sha256=$($apkInfo.Sha256)"
        Write-Info "APK signer cert SHA-256: $($apkInfo.CertSha256 -join ', ') ($($apkInfo.SignerDns -join '; '))"

        if ($DryRun) {
            Write-Info "DryRun complete: would create draft '$tagName' at $commitSha, upload '$assetName' ($($apkInfo.SizeBytes) bytes, sha256:$($apkInfo.Sha256)), verify asset on draft, then publish."
            return [pscustomobject]@{
                Mode        = "DryRun"
                Repo        = $targetRepo
                CommitSha   = $commitSha
                TagName     = $tagName
                VersionName = $resolvedVersion
                VersionCode = $resolvedVersionCode
                AssetName   = $assetName
                ApkSize     = $apkInfo.SizeBytes
                ApkSha256   = $apkInfo.Sha256
                CertSha256  = $apkInfo.CertSha256
            }
        }

        # Draft -> Upload -> Verify -> Publish lifecycle
        $draftId = 0L
        $draftUrl = ""
        $uploadUrlTemplate = ""
        $partialAssetId = 0L

        if ($null -ne $existingDraft) {
            $draftId = [long]$existingDraft.id
            $resumeCheck = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$targetRepo/releases/$draftId" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
            if ($resumeCheck.StatusCode -ne 200 -or -not [bool]$resumeCheck.Data.draft -or
                [long]$resumeCheck.Data.id -ne $draftId -or [string]$resumeCheck.Data.tag_name -ne $tagName -or
                [string]$resumeCheck.Data.target_commitish -ne $commitSha) {
                throw "Draft release id=$draftId changed during the build. Refusing to modify its assets."
            }
            $existingDraft = $resumeCheck.Data
            $draftUrl = [string]$existingDraft.html_url
            $uploadUrlTemplate = [string]$existingDraft.upload_url
            Write-Info "Resuming draft release id=$draftId ($draftUrl)..."

            $existingAssets = @()
            if ($null -ne $existingDraft.assets) { $existingAssets = @($existingDraft.assets) }
            foreach ($a in $existingAssets) {
                if ([string]$a.name -eq $assetName) {
                    if (-not $ReplaceDraftAsset) {
                        Write-DraftFailureGuidance -RepoSlug $targetRepo -DraftId $draftId -DraftUrl $draftUrl -PartialAssetId ([long]$a.id) -AssetName $assetName -CommitSha $commitSha -Reason "Draft already contains asset '$assetName' (id=$($a.id), state=$($a.state)). Pass -ReplaceDraftAsset or delete it manually."
                        throw "Draft release id=$draftId already contains asset '$assetName' (id=$($a.id))."
                    }
                    $delResp = & $ApiInvoker -Method "DELETE" -Uri "https://api.github.com/repos/$targetRepo/releases/assets/$($a.id)" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
                    if ($delResp.StatusCode -lt 200 -or $delResp.StatusCode -ge 300) {
                        Write-DraftFailureGuidance -RepoSlug $targetRepo -DraftId $draftId -DraftUrl $draftUrl -PartialAssetId ([long]$a.id) -AssetName $assetName -CommitSha $commitSha -Reason "Failed to delete existing draft asset id=$($a.id) (HTTP $($delResp.StatusCode)): $($delResp.ErrorText)"
                        throw "Failed to delete existing draft asset id=$($a.id) (HTTP $($delResp.StatusCode))."
                    }
                    Write-Info "Deleted stale draft asset id=$($a.id) ('$assetName')."
                }
            }
        } else {
            $createBody = @{
                tag_name         = $tagName
                target_commitish = $commitSha
                name             = $tagName
                body             = $releaseNotes
                draft            = $true
                prerelease       = [bool]$Prerelease
            }
            Write-Info "Creating draft release $tagName at $commitSha..."
            $createResp = & $ApiInvoker -Method "POST" -Uri "https://api.github.com/repos/$targetRepo/releases" -Token $Token -Body $createBody -InFile "" -ContentType "application/json; charset=utf-8"
            if ($createResp.StatusCode -lt 200 -or $createResp.StatusCode -ge 300) {
                throw "Failed to create draft release '$tagName' (HTTP $($createResp.StatusCode)): $($createResp.ErrorText)"
            }
            if ($null -eq $createResp.Data -or -not [bool]$createResp.Data.draft -or [string]$createResp.Data.tag_name -ne $tagName) {
                throw "Created release did not return expected draft state for tag '$tagName'."
            }
            $draftId = [long]$createResp.Data.id
            $draftUrl = [string]$createResp.Data.html_url
            $uploadUrlTemplate = [string]$createResp.Data.upload_url
            Write-Info "Created draft release id=$draftId ($draftUrl)."
        }

        try {
            $baseUploadUrl = ($uploadUrlTemplate -replace '\{\?.*\}$', '')
            if ([string]::IsNullOrWhiteSpace($baseUploadUrl)) {
                throw "Draft release id=$draftId did not provide a valid upload_url."
            }
            $uploadUri = $baseUploadUrl + "?name=$([uri]::EscapeDataString($assetName))"
            Write-Info "Uploading $assetName ($($apkInfo.SizeBytes) bytes) to draft id=$draftId..."
            $uploadResp = & $ApiInvoker -Method "POST" -Uri $uploadUri -Token $Token -Body $null -InFile $apkInfo.ApkPath -ContentType "application/vnd.android.package-archive"
            if ($uploadResp.StatusCode -lt 200 -or $uploadResp.StatusCode -ge 300) {
                throw "Asset upload failed (HTTP $($uploadResp.StatusCode)): $($uploadResp.ErrorText)"
            }
            $uploadedAsset = $uploadResp.Data
            if ($null -eq $uploadedAsset) {
                throw "Asset upload returned an empty response body."
            }
            $partialAssetId = [long]$uploadedAsset.id
            if ($partialAssetId -le 0) {
                throw "Uploaded asset did not return a valid asset id."
            }
            if ([string]$uploadedAsset.name -ne $assetName) {
                throw "Uploaded asset name mismatch: expected '$assetName', got '$($uploadedAsset.name)'."
            }
            if ([string]$uploadedAsset.state -ne "uploaded") {
                throw "Uploaded asset state is '$($uploadedAsset.state)', expected 'uploaded'."
            }
            if ([long]$uploadedAsset.size -ne $apkInfo.SizeBytes) {
                throw "Uploaded asset size mismatch: expected $($apkInfo.SizeBytes), got $($uploadedAsset.size)."
            }
            if ($null -ne $uploadedAsset.PSObject.Properties["digest"] -and -not [string]::IsNullOrWhiteSpace([string]$uploadedAsset.digest)) {
                $expectedDigest = "sha256:$($apkInfo.Sha256)"
                if (([string]$uploadedAsset.digest).ToLowerInvariant() -ne $expectedDigest) {
                    throw "Uploaded asset digest mismatch: expected '$expectedDigest', got '$($uploadedAsset.digest)'."
                }
            }

            # Re-fetch draft release to verify the asset belongs to THIS draft and is complete.
            Write-Info "Verifying asset belongs to draft id=$draftId..."
            $verifyResp = & $ApiInvoker -Method "GET" -Uri "https://api.github.com/repos/$targetRepo/releases/$draftId" -Token $Token -Body $null -InFile "" -ContentType "application/json; charset=utf-8"
            if ($verifyResp.StatusCode -lt 200 -or $verifyResp.StatusCode -ge 300) {
                throw "Failed to re-fetch draft release id=$draftId for asset verification (HTTP $($verifyResp.StatusCode)): $($verifyResp.ErrorText)"
            }
            $verifiedDraft = $verifyResp.Data
            if (-not [bool]$verifiedDraft.draft) {
                throw "Expected release id=$draftId to still be a draft before publishing."
            }
            if ([long]$verifiedDraft.id -ne $draftId -or [string]$verifiedDraft.tag_name -ne $tagName -or
                [string]$verifiedDraft.target_commitish -ne $commitSha) {
                throw "Draft release id=$draftId no longer matches tag '$tagName' and commit '$commitSha'."
            }
            $allApkAssets = @($verifiedDraft.assets | Where-Object { [string]$_.name -match '\.apk$' })
            if ($allApkAssets.Count -ne 1) {
                $apkNames = ($allApkAssets | ForEach-Object { "$($_.name) (id=$($_.id))" }) -join ", "
                throw "Expected exactly 1 .apk asset on draft id=$draftId, found $($allApkAssets.Count): [$apkNames]."
            }
            $matchingAssets = @($verifiedDraft.assets | Where-Object { [string]$_.name -eq $assetName })
            if ($matchingAssets.Count -ne 1) {
                throw "Expected exactly 1 asset named '$assetName' on draft id=$draftId, found $($matchingAssets.Count)."
            }
            $verifiedAsset = $matchingAssets[0]
            if ([long]$verifiedAsset.id -ne $partialAssetId) {
                throw "Asset id mismatch on draft id=${draftId}: expected $partialAssetId, found $($verifiedAsset.id)."
            }
            if ([string]$verifiedAsset.state -ne "uploaded") {
                throw "Verified asset state on draft id=$draftId is '$($verifiedAsset.state)', expected 'uploaded'."
            }
            if ([long]$verifiedAsset.size -ne $apkInfo.SizeBytes) {
                throw "Verified asset size mismatch on draft id=${draftId}: expected $($apkInfo.SizeBytes), got $($verifiedAsset.size)."
            }
            if ($null -ne $verifiedAsset.PSObject.Properties["digest"] -and -not [string]::IsNullOrWhiteSpace([string]$verifiedAsset.digest)) {
                $expectedDigest = "sha256:$($apkInfo.Sha256)"
                if (([string]$verifiedAsset.digest).ToLowerInvariant() -ne $expectedDigest) {
                    throw "Verified asset digest mismatch on draft id=${draftId}: expected '$expectedDigest', got '$($verifiedAsset.digest)'."
                }
            }

            $tagCommitAtPublish = Resolve-RemoteTagCommitSha -RepoSlug $targetRepo -TagName $tagName -Token $Token -ApiInvoker $ApiInvoker
            if ($null -ne $tagCommitAtPublish -and $tagCommitAtPublish -ne $commitSha) {
                throw "Remote tag '$tagName' changed during the build or upload. Refusing to publish."
            }
            Write-Info "Publishing draft release id=$draftId ($tagName)..."
            $publishBody = @{
                draft      = $false
                prerelease = [bool]$Prerelease
            }
            $publishResp = & $ApiInvoker -Method "PATCH" -Uri "https://api.github.com/repos/$targetRepo/releases/$draftId" -Token $Token -Body $publishBody -InFile "" -ContentType "application/json; charset=utf-8"
            if ($publishResp.StatusCode -lt 200 -or $publishResp.StatusCode -ge 300) {
                throw "Failed to publish draft release id=$draftId (HTTP $($publishResp.StatusCode)): $($publishResp.ErrorText)"
            }
            if ([bool]$publishResp.Data.draft) {
                throw "Release id=$draftId remained in draft state after publish PATCH."
            }

            $publishedUrl = [string]$publishResp.Data.html_url
            $assetDownloadUrl = [string]$verifiedAsset.browser_download_url
            Write-Info "Published: $publishedUrl"
            Write-Info "Asset URL: $assetDownloadUrl"
            Write-Info "Asset SHA-256: $($apkInfo.Sha256)"
            return [pscustomobject]@{
                Mode        = "Published"
                Repo        = $targetRepo
                CommitSha   = $commitSha
                TagName     = $tagName
                VersionName = $resolvedVersion
                VersionCode = $resolvedVersionCode
                ReleaseId   = $draftId
                HtmlUrl     = $publishedUrl
                AssetId     = $partialAssetId
                AssetName   = $assetName
                AssetUrl    = $assetDownloadUrl
                ApkSize     = $apkInfo.SizeBytes
                ApkSha256   = $apkInfo.Sha256
                CertSha256  = $apkInfo.CertSha256
            }
        } catch {
            Write-DraftFailureGuidance `
                -RepoSlug $targetRepo `
                -DraftId $draftId `
                -DraftUrl $draftUrl `
                -PartialAssetId $partialAssetId `
                -AssetName $assetName `
                -CommitSha $commitSha `
                -Reason $_.Exception.Message
            throw
        }
    } finally {
        $env:ANDROID_HOME = $prevAndroidHome
        $env:ANDROID_SDK_ROOT = $prevAndroidSdkRoot
        if ($worktreeAdded) {
            $rmRes = & $GitInvoker -WorkingDirectory $RootDir -GitArgs @("worktree", "remove", "--force", $worktreeDir)
            if ($rmRes.ExitCode -ne 0) {
                Write-Warn "Failed to remove temporary worktree '$worktreeDir': $($rmRes.Output -join ' ')"
            }
        }
        if (Test-Path $worktreeDir) {
            Remove-Item -Path $worktreeDir -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

# Only execute automatically when invoked directly (allows dot-sourcing for tests).
if ($MyInvocation.InvocationName -ne '.') {
    $rootDir = Split-Path -Parent $PSScriptRoot
    Invoke-PublishRelease `
        -RootDir $rootDir `
        -Ref $Ref `
        -TargetBranch $TargetBranch `
        -Repo $Repo `
        -Version $Version `
        -VersionCode $VersionCode `
        -PreviousVersionCode $PreviousVersionCode `
        -Notes $Notes `
        -ExpectedCertSha256 $ExpectedCertSha256 `
        -Token $Token `
        -RemoteName $RemoteName `
        -SdkBuildToolsDir $SdkBuildToolsDir `
        -ApplicationId $ApplicationId `
        -ResumeDraftId $ResumeDraftId `
        -ReplaceDraftAsset:$ReplaceDraftAsset `
        -Prerelease:$Prerelease `
        -AllowDebugSigning:$AllowDebugSigning `
        -AllowDetachedCommit:$AllowDetachedCommit `
        -SkipTests:$SkipTests `
        -GradleOffline:$GradleOffline `
        -ValidateOnly:$ValidateOnly `
        -DryRun:$DryRun
}
