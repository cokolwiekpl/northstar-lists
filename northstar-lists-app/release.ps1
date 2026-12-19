<#
.SYNOPSIS
Builds the signed release APK and uploads it to the server, where installed apps find it as an update.

.DESCRIPTION
Reads versionCode and versionName from app/build.gradle.kts; raise both there before running this.
The password is taken from -Password, then from the APP_PASSWORD environment variable, and is asked for otherwise.

.EXAMPLE
.\release.ps1 -Server https://lists.example.com
#>
param(
    [Parameter(Mandatory = $true)][string]$Server,
    [string]$Password = $env:APP_PASSWORD,
    # Upload the APK that is already built instead of building it again.
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $gradle = Get-Content 'app/build.gradle.kts' -Raw
    $versionCode = [int][regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value
    $versionName = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
    if ($versionCode -lt 1 -or -not $versionName) { throw 'Could not read the version from app/build.gradle.kts.' }

    if (-not (Test-Path 'keystore.properties')) {
        throw 'keystore.properties is missing: the build would be signed with a debug key and phones would refuse it as an update.'
    }

    if (-not $Password) {
        $secure = Read-Host 'Server password (APP_PASSWORD)' -AsSecureString
        $Password = [System.Net.NetworkCredential]::new('', $secure).Password
    }

    $base = $Server.TrimEnd('/')
    $login = Invoke-RestMethod -Method Post -Uri "$base/api/login" -ContentType 'application/json' `
        -Body (@{ password = $Password; device = 'release script' } | ConvertTo-Json)
    $headers = @{ Authorization = "Bearer $($login.token)" }

    try {
        $current = $null
        try { $current = Invoke-RestMethod -Uri "$base/api/app" -Headers $headers } catch { }
        if ($current -and $current.versionCode -ge $versionCode) {
            throw "The server already has version $($current.versionName) (code $($current.versionCode)). Raise versionCode and versionName in app/build.gradle.kts first."
        }

        if (-not $SkipBuild) {
            & .\gradlew.bat :app:assembleRelease
            if ($LASTEXITCODE -ne 0) { throw 'The build failed.' }
        }

        $apk = 'app/build/outputs/apk/release/app-release.apk'
        if (-not (Test-Path $apk)) { throw "There is no $apk." }

        $release = Invoke-RestMethod -Method Put -Headers $headers -InFile $apk `
            -ContentType 'application/vnd.android.package-archive' `
            -Uri "$base/api/app?versionCode=$versionCode&versionName=$versionName"
        Write-Host "Uploaded version $($release.versionName) (code $($release.versionCode), $($release.size) bytes) to $base."
    }
    finally {
        try {
            Invoke-RestMethod -Method Post -Uri "$base/api/logout" -Headers $headers -ContentType 'application/json' -Body '{}' | Out-Null
        } catch { }
    }
}
finally {
    Pop-Location
}
