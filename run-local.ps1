$ErrorActionPreference = "Stop"

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.12"
}

$env:Path = "$env:JAVA_HOME\bin;$env:Path"

if (-not $env:SPRING_PROFILES_ACTIVE) {
    $env:SPRING_PROFILES_ACTIVE = "local"
}

& "$PSScriptRoot\mvnw.cmd" spring-boot:run
