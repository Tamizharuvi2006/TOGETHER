param([string[]]$Tasks = @('assembleDebug', 'testDebugUnitTest', 'lintDebug'))
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'D:\tools\android\java\jdk-17.0.21.1+2'
$env:GRADLE_USER_HOME = 'D:\tools\android\gradle-cache'
$env:ANDROID_USER_HOME = 'D:\tools\android\user'
Push-Location $PSScriptRoot
try { & "$PSScriptRoot\gradlew.bat" @Tasks --console=plain; if ($LASTEXITCODE -ne 0) { throw 'Gradle failed' } } finally { Pop-Location }
