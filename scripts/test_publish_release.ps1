<#
.SYNOPSIS
    Offline stub-based tests for scripts/publish_release.ps1.
    Never calls real GitHub write APIs, never uses real tokens, never modifies git or gradle.properties.
#>
Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$scriptPath = Join-Path $PSScriptRoot "publish_release.ps1"
. $scriptPath

$passed = 0
$failed = 0

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) { throw "Assertion failed: $Message" }
}

function Assert-Equal {
    param($Expected, $Actual, [string]$Message)
    if ($Expected -ne $Actual) {
        throw "Assertion failed ($Message): expected '$Expected', got '$Actual'"
    }
}

function Assert-Throws {
    param([scriptblock]$Action, [string]$ExpectedPattern, [string]$Message)
    $threw = $false
    $errMsg = ""
    try {
        & $Action | Out-Null
    } catch {
        $threw = $true
        $errMsg = $_.Exception.Message
    }
    if (-not $threw) {
        throw "Assertion failed ($Message): expected exception matching '$ExpectedPattern', but no exception was thrown."
    }
    if ($errMsg -notmatch $ExpectedPattern) {
        throw "Assertion failed ($Message): exception '$errMsg' did not match '$ExpectedPattern'."
    }
}

function Run-Test {
    param([string]$Name, [scriptblock]$Body)
    try {
        & $Body
        $script:passed++
        Write-Host "[PASS] $Name"
    } catch {
        $script:failed++
        Write-Host "[FAIL] $Name :: $($_.Exception.Message)"
    }
}

# Prepare a fake Android SDK build-tools dir in temp.
$tempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("pubtest-" + [guid]::NewGuid().ToString("N"))
$fakeBuildTools = Join-Path $tempRoot "build-tools\35.0.0"
$fakeRepoRoot = Join-Path $tempRoot "repo"
New-Item -ItemType Directory -Path $fakeBuildTools -Force | Out-Null
New-Item -ItemType Directory -Path $fakeRepoRoot -Force | Out-Null
Set-Content -Path (Join-Path $fakeBuildTools "apksigner.bat") -Value "@echo off" -Encoding ASCII
Set-Content -Path (Join-Path $fakeBuildTools "aapt2.exe") -Value "stub" -Encoding ASCII

$commitSha = "327c1b08b1d17acf49619e64373c358716a348ee"
$otherSha = "c7c2fe0000000000000000000000000000000000"
$releaseCert = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
$wrongCert = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
$fakeApkBytes = [System.Text.Encoding]::UTF8.GetBytes("fake-apk-content-for-stub-test")
$sha256Alg = [System.Security.Cryptography.SHA256]::Create()
$fakeApkHash = ([BitConverter]::ToString($sha256Alg.ComputeHash($fakeApkBytes)) -replace '-', '').ToLowerInvariant()
$fakeApkSize = [long]$fakeApkBytes.Length

function New-MockContext {
    param(
        [string]$CertSha = $releaseCert,
        [string]$SignerDn = "CN=Release, O=Example, C=US",
        [string]$ApkVersionName = "1.1.0",
        [int]$ApkVersionCode = 2,
        [bool]$CommitOnRemote = $true,
        [string]$CompareStatus = "identical",
        [object]$RemoteTagObj = $null,
        [object[]]$ExistingReleases = @(),
        [bool]$FailUpload = $false,
        [string]$UploadedState = "uploaded",
        [long]$UploadedSize = -1,
        [string]$UploadedDigest = "",
        [bool]$FailVerifyRefetch = $false,
        [string]$DraftTargetAfterUpload = "",
        [bool]$FailPublishPatch = $false,
        [string[]]$DirtyFiles = @(" M app/src/main/java/Foo.kt"),
        [string]$LocalTagSha = ""
    )
    $commitSha = $script:commitSha
    $otherSha = $script:otherSha
    $fakeApkBytes = $script:fakeApkBytes
    $fakeApkHash = $script:fakeApkHash
    $fakeApkSize = $script:fakeApkSize
    $state = [hashtable]@{
        Calls            = New-Object System.Collections.Generic.List[string]
        WorktreePath     = ""
        WorktreeRemoved  = $false
        GradleArgs       = @()
        DraftCreated     = $null
        DraftPublished   = $false
        CreatedDraftId   = 9001L
        UploadedAssetId  = 7001L
        AssetsOnDraft    = New-Object System.Collections.Generic.List[object]
        LocalPropsWrites = 0
        Releases         = New-Object System.Collections.Generic.List[object]
    }
    foreach ($r in $ExistingReleases) { $state.Releases.Add($r) }

    $gitInvoker = {
        param([string]$WorkingDirectory, [string[]]$GitArgs)
        $joined = $GitArgs -join " "
        $state.Calls.Add("GIT:$joined")
        if ($GitArgs[0] -eq "status" -and $GitArgs[1] -eq "--porcelain") {
            if ($WorkingDirectory -eq $state.WorktreePath) {
                return [pscustomobject]@{ ExitCode = 0; Output = @() }
            }
            return [pscustomobject]@{ ExitCode = 0; Output = $DirtyFiles }
        }
        if ($GitArgs[0] -eq "rev-parse" -and $GitArgs -contains "refs/tags/v1.1.0^{commit}") {
            if (-not [string]::IsNullOrEmpty($LocalTagSha)) {
                return [pscustomobject]@{ ExitCode = 0; Output = @($LocalTagSha) }
            }
            return [pscustomobject]@{ ExitCode = 128; Output = @() }
        }
        if ($GitArgs[0] -eq "rev-parse" -and $GitArgs[1] -eq "--verify") {
            if ($GitArgs[2] -eq "$commitSha^{commit}" -or $GitArgs[2] -eq "main^{commit}" -or $GitArgs[2] -eq "327c1b0^{commit}") {
                return [pscustomobject]@{ ExitCode = 0; Output = @($commitSha) }
            }
            return [pscustomobject]@{ ExitCode = 128; Output = @("fatal: Needed a single revision") }
        }
        if ($GitArgs[0] -eq "show" -and $GitArgs[1] -eq "${commitSha}:gradle.properties") {
            return [pscustomobject]@{
                ExitCode = 0
                Output   = @(
                    "APP_VERSION_CODE=2",
                    "APP_VERSION_NAME=1.1.0",
                    "GITHUB_REPO=cycle123123123/javlib-forum-android"
                )
            }
        }
        if ($GitArgs[0] -eq "remote" -and $GitArgs[1] -eq "get-url") {
            return [pscustomobject]@{ ExitCode = 0; Output = @("https://github.com/cycle123123123/javlib-forum-android.git") }
        }
        if ($GitArgs[0] -eq "worktree" -and $GitArgs[1] -eq "add") {
            $wt = $GitArgs[3]
            $state.WorktreePath = $wt
            New-Item -ItemType Directory -Path (Join-Path $wt "app\build\outputs\apk\release") -Force | Out-Null
            Set-Content -Path (Join-Path $wt "gradlew.bat") -Value "@echo off" -Encoding ASCII
            return [pscustomobject]@{ ExitCode = 0; Output = @("Preparing worktree") }
        }
        if ($GitArgs[0] -eq "worktree" -and $GitArgs[1] -eq "remove") {
            $state.WorktreeRemoved = $true
            if (Test-Path $GitArgs[3]) {
                Remove-Item -Path $GitArgs[3] -Recurse -Force -ErrorAction SilentlyContinue
            }
            return [pscustomobject]@{ ExitCode = 0; Output = @() }
        }
        return [pscustomobject]@{ ExitCode = 1; Output = @("unexpected git call: $joined") }
    }.GetNewClosure()

    $toolInvoker = {
        param([string]$Executable, [string[]]$ToolArgs, [string]$WorkingDirectory)
        $leaf = Split-Path -Leaf $Executable
        $state.Calls.Add("TOOL:$leaf $($ToolArgs -join ' ')")
        if ($leaf -eq "gradlew.bat") {
            $state.GradleArgs = $ToolArgs
            $apkOut = Join-Path $WorkingDirectory "app\build\outputs\apk\release\app-release.apk"
            [System.IO.File]::WriteAllBytes($apkOut, $fakeApkBytes)
            return [pscustomobject]@{ ExitCode = 0; Output = @("BUILD SUCCESSFUL") }
        }
        if ($leaf -eq "apksigner.bat") {
            return [pscustomobject]@{
                ExitCode = 0
                Output   = @(
                    "Verifies",
                    "Number of signers: 1",
                    "Signer #1 certificate DN: $SignerDn",
                    "Signer #1 certificate SHA-256 digest: $CertSha"
                )
            }
        }
        if ($leaf -eq "aapt2.exe") {
            return [pscustomobject]@{
                ExitCode = 0
                Output   = @(
                    "package: name='com.javlib.forum' versionCode='$ApkVersionCode' versionName='$ApkVersionName'"
                )
            }
        }
        return [pscustomobject]@{ ExitCode = 1; Output = @("unexpected tool: $Executable") }
    }.GetNewClosure()

    $apiInvoker = {
        param([string]$Method, [string]$Uri, [string]$Token, [object]$Body, [string]$InFile, [string]$ContentType)
        $state.Calls.Add("API:$Method $Uri")
        if ($Method -eq "GET" -and $Uri -eq "https://api.github.com/repos/cycle123123123/javlib-forum-android") {
            return [pscustomobject]@{ StatusCode = 200; Data = [pscustomobject]@{ default_branch = "main" }; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/commits/$commitSha$") {
            if (-not $CommitOnRemote) {
                return [pscustomobject]@{ StatusCode = 404; Data = $null; NextUrl = $null; ErrorText = "No commit found" }
            }
            return [pscustomobject]@{ StatusCode = 200; Data = [pscustomobject]@{ sha = $commitSha }; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/compare/") {
            return [pscustomobject]@{ StatusCode = 200; Data = [pscustomobject]@{ status = $CompareStatus }; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/git/ref/tags/") {
            if ($null -eq $RemoteTagObj) {
                return [pscustomobject]@{ StatusCode = 404; Data = $null; NextUrl = $null; ErrorText = "Not Found" }
            }
            return [pscustomobject]@{ StatusCode = 200; Data = [pscustomobject]@{ object = $RemoteTagObj }; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/git/tags/") {
            return [pscustomobject]@{ StatusCode = 200; Data = [pscustomobject]@{ object = [pscustomobject]@{ type = "commit"; sha = $otherSha } }; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/releases\?per_page=100$") {
            return [pscustomobject]@{ StatusCode = 200; Data = $state.Releases.ToArray(); NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "POST" -and $Uri -eq "https://api.github.com/repos/cycle123123123/javlib-forum-android/releases") {
            if (-not $Body.draft) {
                throw "BUG: script tried to create a non-draft release!"
            }
            $state.DraftCreated = $Body
            $draftObj = [pscustomobject]@{
                id               = $state.CreatedDraftId
                tag_name         = $Body.tag_name
                target_commitish = $Body.target_commitish
                draft            = $true
                prerelease       = $Body.prerelease
                html_url         = "https://github.com/cycle123123123/javlib-forum-android/releases/tag/untagged-draft"
                upload_url       = "https://uploads.github.com/repos/cycle123123123/javlib-forum-android/releases/$($state.CreatedDraftId)/assets{?name,label}"
                assets           = @()
            }
            $state.Releases.Add($draftObj)
            return [pscustomobject]@{ StatusCode = 201; Data = $draftObj; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "POST" -and $Uri -match "^https://uploads\.github\.com/.*/assets\?name=") {
            if ($FailUpload) {
                return [pscustomobject]@{ StatusCode = 502; Data = $null; NextUrl = $null; ErrorText = "Bad Gateway" }
            }
            $nameMatch = [regex]::Match($Uri, 'name=([^&]+)')
            $assetName = [uri]::UnescapeDataString($nameMatch.Groups[1].Value)
            $sz = if ($UploadedSize -ge 0) { $UploadedSize } else { $fakeApkSize }
            $dig = if (-not [string]::IsNullOrEmpty($UploadedDigest)) { $UploadedDigest } else { "sha256:$fakeApkHash" }
            $assetObj = [pscustomobject]@{
                id                   = $state.UploadedAssetId
                name                 = $assetName
                state                = $UploadedState
                size                 = $sz
                digest               = $dig
                browser_download_url = "https://github.com/cycle123123123/javlib-forum-android/releases/download/v1.1.0/$assetName"
            }
            $state.AssetsOnDraft.Add($assetObj)
            if ($DraftTargetAfterUpload) {
                $state.Releases[$state.Releases.Count - 1].target_commitish = $DraftTargetAfterUpload
            }
            return [pscustomobject]@{ StatusCode = 201; Data = $assetObj; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "DELETE" -and $Uri -match "/releases/assets/(\d+)$") {
            $delId = [long]$Matches[1]
            $keep = @($state.AssetsOnDraft | Where-Object { [long]$_.id -ne $delId })
            $state.AssetsOnDraft.Clear()
            foreach ($k in $keep) { $state.AssetsOnDraft.Add($k) }
            return [pscustomobject]@{ StatusCode = 204; Data = $null; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "GET" -and $Uri -match "/releases/(\d+)$") {
            $rid = [long]$Matches[1]
            if ($FailVerifyRefetch) {
                return [pscustomobject]@{ StatusCode = 500; Data = $null; NextUrl = $null; ErrorText = "Server error" }
            }
            $found = $state.Releases | Where-Object { [long]$_.id -eq $rid } | Select-Object -First 1
            if ($null -eq $found) {
                return [pscustomobject]@{ StatusCode = 404; Data = $null; NextUrl = $null; ErrorText = "Not Found" }
            }
            $draftView = [pscustomobject]@{
                id               = $found.id
                tag_name         = $found.tag_name
                target_commitish = $found.target_commitish
                draft            = $found.draft
                prerelease       = $found.prerelease
                html_url         = $found.html_url
                upload_url       = $found.upload_url
                assets           = $state.AssetsOnDraft.ToArray()
            }
            return [pscustomobject]@{ StatusCode = 200; Data = $draftView; NextUrl = $null; ErrorText = "" }
        }
        if ($Method -eq "PATCH" -and $Uri -match "/releases/(\d+)$") {
            if ($FailPublishPatch) {
                return [pscustomobject]@{ StatusCode = 500; Data = $null; NextUrl = $null; ErrorText = "Publish failed" }
            }
            $state.DraftPublished = ($Body.draft -eq $false)
            return [pscustomobject]@{
                StatusCode = 200
                Data       = [pscustomobject]@{
                    id       = [long]$Matches[1]
                    tag_name = "v1.1.0"
                    draft    = $Body.draft
                    html_url = "https://github.com/cycle123123123/javlib-forum-android/releases/tag/v1.1.0"
                }
                NextUrl    = $null
                ErrorText  = ""
            }
        }
        return [pscustomobject]@{ StatusCode = 500; Data = $null; NextUrl = $null; ErrorText = "Unexpected API call: $Method $Uri" }
    }.GetNewClosure()

    return [pscustomobject]@{
        State       = $state
        GitInvoker  = $gitInvoker
        ToolInvoker = $toolInvoker
        ApiInvoker  = $apiInvoker
    }
}

try {
    Run-Test "Helper: Parse-GitHubRepoFromUrl handles HTTPS and SSH" {
        Assert-Equal "owner/repo" (Parse-GitHubRepoFromUrl "https://github.com/owner/repo.git") "https .git"
        Assert-Equal "owner/repo" (Parse-GitHubRepoFromUrl "https://github.com/owner/repo") "https"
        Assert-Equal "owner/repo" (Parse-GitHubRepoFromUrl "git@github.com:owner/repo.git") "ssh"
        Assert-True ($null -eq (Parse-GitHubRepoFromUrl "https://gitlab.com/owner/repo.git")) "non-github"
    }

    Run-Test "Helper: Compare-VersionNames handles semver and prerelease" {
        Assert-Equal 1 (Compare-VersionNames "1.2.0" "1.1.9") "minor bump"
        Assert-Equal -1 (Compare-VersionNames "1.0.9" "1.1.0") "older"
        Assert-Equal 0 (Compare-VersionNames "v1.1.0" "1.1.0") "equal"
        Assert-Equal -1 (Compare-VersionNames "1.1.0-alpha.1" "1.1.0") "prerelease < release"
    }

    Run-Test "Dirty working tree is preserved and build runs in clean detached worktree" {
        $ctx = New-MockContext -DirtyFiles @(" M gradle.properties", "?? temp.txt")
        $res = Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        Assert-Equal "DryRun" $res.Mode "mode"
        Assert-True ($ctx.State.WorktreeRemoved) "worktree cleaned up"
        Assert-True (@($ctx.State.Calls | Where-Object { $_ -like "API:POST*" -or $_ -like "API:PATCH*" -or $_ -like "API:DELETE*" }).Count -eq 0) "no write API in DryRun"
        Assert-True ($ctx.State.GradleArgs -contains "-PAPP_VERSION_NAME=1.1.0") "versionName arg passed"
        Assert-True ($ctx.State.GradleArgs -contains "-PAPP_VERSION_CODE=2") "versionCode arg passed"
    }

    Run-Test "Rejects commit not pushed to target GitHub repo" {
        $ctx = New-MockContext -CommitOnRemote $false
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "NOT available on GitHub" "unpushed commit"
    }

    Run-Test "Rejects commit not on target branch unless AllowDetachedCommit" {
        $ctx = New-MockContext -CompareStatus "diverged"
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "not an ancestor of remote branch" "diverged commit"
    }

    Run-Test "Rejects version rollback and inconsistent override" {
        $ctx = New-MockContext
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -Version "1.2.0" -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "explicit -VersionCode" "override without versionCode"

        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -Version "1.0.9" -VersionCode 3 -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Rollback blocked" "lower versionName"

        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -PreviousVersionCode 2 -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Rollback blocked" "not newer than PreviousVersionCode"
    }

    Run-Test "Rejects rollback against existing published release" {
        $pubRel = [pscustomobject]@{ id = 1L; tag_name = "v1.2.0"; draft = $false; prerelease = $false; html_url = "https://example.com/1" }
        $ctx = New-MockContext -ExistingReleases @($pubRel)
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "strictly newer than highest published release" "rollback against published"
    }

    Run-Test "Rejects existing published release with same tag" {
        $pubRel = [pscustomobject]@{ id = 1L; tag_name = "v1.1.0"; draft = $false; prerelease = $false; html_url = "https://example.com/1" }
        $ctx = New-MockContext -ExistingReleases @($pubRel)
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Published release conflict" "same tag published"
    }

    Run-Test "Rejects remote tag pointing to different commit (including annotated tag)" {
        $ctx = New-MockContext -RemoteTagObj ([pscustomobject]@{ type = "commit"; sha = $otherSha })
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Remote tag conflict" "lightweight tag conflict"

        $ctx2 = New-MockContext -RemoteTagObj ([pscustomobject]@{ type = "tag"; sha = "1111111111111111111111111111111111111111" })
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx2.GitInvoker -ToolInvoker $ctx2.ToolInvoker -ApiInvoker $ctx2.ApiInvoker
        } "Remote tag conflict" "annotated tag conflict"
    }

    Run-Test "Rejects APK certificate mismatch and Android Debug cert without flag" {
        $ctx = New-MockContext -CertSha $wrongCert
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "certificate SHA-256 mismatch" "cert mismatch"

        $ctxDbg = New-MockContext -CertSha $releaseCert -SignerDn "C=US, O=Android, CN=Android Debug"
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctxDbg.GitInvoker -ToolInvoker $ctxDbg.ToolInvoker -ApiInvoker $ctxDbg.ApiInvoker
        } "Android Debug certificate" "debug cert blocked"

        $resDbg = Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -AllowDebugSigning -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctxDbg.GitInvoker -ToolInvoker $ctxDbg.ToolInvoker -ApiInvoker $ctxDbg.ApiInvoker
        Assert-Equal "DryRun" $resDbg.Mode "debug cert allowed with explicit match + switch"
    }

    Run-Test "Rejects APK version metadata mismatch" {
        $ctx = New-MockContext -ApkVersionName "1.0.0" -ApkVersionCode 1
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -SdkBuildToolsDir $fakeBuildTools -DryRun -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "APK versionName mismatch" "badging mismatch"
    }

    Run-Test "Upload failure preserves draft and does not publish" {
        $ctx = New-MockContext -FailUpload $true
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Asset upload failed" "upload failure"
        Assert-True ($null -ne $ctx.State.DraftCreated -and $ctx.State.DraftCreated.draft -eq $true) "draft created"
        Assert-True (-not $ctx.State.DraftPublished) "draft NOT published"
        Assert-True ($ctx.State.WorktreeRemoved) "worktree cleaned up"
    }

    Run-Test "Digest/size/state mismatch keeps draft unpublished" {
        $ctx = New-MockContext -UploadedDigest "sha256:0000000000000000000000000000000000000000000000000000000000000000"
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "digest mismatch" "bad digest"
        Assert-True (-not $ctx.State.DraftPublished) "draft NOT published on digest mismatch"

        $ctx2 = New-MockContext -UploadedState "starter"
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx2.GitInvoker -ToolInvoker $ctx2.ToolInvoker -ApiInvoker $ctx2.ApiInvoker
        } "expected 'uploaded'" "incomplete asset state"
        Assert-True (-not $ctx2.State.DraftPublished) "draft NOT published on starter state"
    }

    Run-Test "Draft commit changed after upload blocks publication" {
        $ctx = New-MockContext -DraftTargetAfterUpload ("f" * 40)
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "no longer matches tag"
        Assert-True (-not $ctx.State.DraftPublished) "changed draft remains unpublished"
    }

    Run-Test "Full flow: create draft -> upload -> verify on draft -> publish" {
        $ctx = New-MockContext
        $res = Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -Notes "Stub release" -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        Assert-Equal "Published" $res.Mode "published mode"
        Assert-Equal $commitSha $res.CommitSha "commit sha"
        Assert-Equal "v1.1.0" $res.TagName "tag"
        Assert-Equal $fakeApkHash $res.ApkSha256 "apk hash"
        Assert-True ($ctx.State.DraftCreated.draft -eq $true) "created as draft"
        Assert-True ($ctx.State.DraftCreated.target_commitish -eq $commitSha) "pinned target_commitish"
        Assert-True ($ctx.State.DraftPublished) "published after verify"
        Assert-True ($ctx.State.WorktreeRemoved) "worktree cleaned up"

        $createIdx = -1; $uploadIdx = -1; $verifyIdx = -1; $patchIdx = -1
        for ($i = 0; $i -lt $ctx.State.Calls.Count; $i++) {
            $c = $ctx.State.Calls[$i]
            if ($c -eq "API:POST https://api.github.com/repos/cycle123123123/javlib-forum-android/releases") { $createIdx = $i }
            elseif ($c -like "API:POST https://uploads.github.com/*") { $uploadIdx = $i }
            elseif ($c -eq "API:GET https://api.github.com/repos/cycle123123123/javlib-forum-android/releases/9001") { $verifyIdx = $i }
            elseif ($c -eq "API:PATCH https://api.github.com/repos/cycle123123123/javlib-forum-android/releases/9001") { $patchIdx = $i }
        }
        Assert-True ($createIdx -ge 0 -and $uploadIdx -gt $createIdx -and $verifyIdx -gt $uploadIdx -and $patchIdx -gt $verifyIdx) "strict lifecycle ordering"
    }

    Run-Test "Resume existing draft replaces stale asset only with ReplaceDraftAsset" {
        $draft = [pscustomobject]@{
            id               = 9001L
            tag_name         = "v1.1.0"
            target_commitish = $commitSha
            draft            = $true
            prerelease       = $false
            html_url         = "https://example.com/draft/9001"
            upload_url       = "https://uploads.github.com/repos/cycle123123123/javlib-forum-android/releases/9001/assets{?name,label}"
            assets           = @([pscustomobject]@{ id = 555L; name = "javlib-forum-v1.1.0.apk"; state = "starter"; size = 0L })
        }
        $ctx = New-MockContext -ExistingReleases @($draft)
        $ctx.State.AssetsOnDraft.Add($draft.assets[0])
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ResumeDraftId 9001 -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "already contains asset" "blocks silent overwrite"

        $res = Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ResumeDraftId 9001 -ReplaceDraftAsset -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        Assert-Equal "Published" $res.Mode "resumed and published"
        Assert-True (@($ctx.State.Calls | Where-Object { $_ -like "API:DELETE */releases/assets/555" }).Count -eq 1) "deleted stale asset"
    }

    Run-Test "Extra unexpected .apk asset on draft blocks publish and preserves draft" {
        $draft = [pscustomobject]@{
            id               = 9001L
            tag_name         = "v1.1.0"
            target_commitish = $commitSha
            draft            = $true
            prerelease       = $false
            html_url         = "https://example.com/draft/9001"
            upload_url       = "https://uploads.github.com/repos/cycle123123123/javlib-forum-android/releases/9001/assets{?name,label}"
            assets           = @([pscustomobject]@{ id = 556L; name = "stale-other.apk"; state = "uploaded"; size = 123L })
        }
        $ctx = New-MockContext -ExistingReleases @($draft)
        $ctx.State.AssetsOnDraft.Add($draft.assets[0])
        Assert-Throws {
            Invoke-PublishRelease -RootDir $fakeRepoRoot -Ref $commitSha -ResumeDraftId 9001 -ExpectedCertSha256 $releaseCert -Token "stub-token" -SdkBuildToolsDir $fakeBuildTools -GitInvoker $ctx.GitInvoker -ToolInvoker $ctx.ToolInvoker -ApiInvoker $ctx.ApiInvoker
        } "Expected exactly 1 \.apk asset" "blocks multiple apk assets"
        Assert-True (-not $ctx.State.DraftPublished) "draft NOT published with extra apk"
    }
} finally {
    if (Test-Path $tempRoot) {
        Remove-Item -Path $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}

Write-Host ""
Write-Host "Summary: $passed passed, $failed failed."
if ($failed -gt 0) { exit 1 }
