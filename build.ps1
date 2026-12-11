param([switch]$Verify, [switch]$DeviceTests)
$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME) {
    $taskJavaCandidates = @("$env:LOCALAPPDATA\Programs\Android Studio\jbr", "$env:ProgramFiles\Android\Android Studio\jbr")
    foreach ($taskJava in $taskJavaCandidates) {
        if (Test-Path -LiteralPath "$taskJava\bin\java.exe") { $env:JAVA_HOME = $taskJava; break }
    }
}
if (-not $env:ANDROID_HOME -and (Test-Path -LiteralPath "$env:LOCALAPPDATA\Android\Sdk")) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
}
$taskGradleTargets = @(':app:assemblePreview')
if ($Verify) { $taskGradleTargets += @(':app:testDebugUnitTest', ':app:lintDebug') }
if ($DeviceTests) { $taskGradleTargets += ':app:connectedDebugAndroidTest' }
Push-Location -LiteralPath $PSScriptRoot
try {
    & .\gradlew.bat @taskGradleTargets --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE" }
    Write-Output (Join-Path $PSScriptRoot 'app\build\outputs\apk\preview\app-preview.apk')
} finally { Pop-Location }
