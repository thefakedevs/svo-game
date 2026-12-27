param(
    [string] $Libraries = (Join-Path $env:APPDATA 'PrismLauncher\libraries'),
    [switch] $Test
)
$ErrorActionPreference = 'Stop'
$paths = @(
    'net\neoforged\neoforge\21.1.268\neoforge-21.1.268-client.jar'
    'net\neoforged\neoforge\21.1.268\neoforge-21.1.268-universal.jar'
    'net\minecraft\client\1.21.1-20240808.144430\client-1.21.1-20240808.144430-srg.jar'
    'net\neoforged\bus\8.0.5\bus-8.0.5.jar'
    'net\neoforged\fancymodloader\loader\4.0.45\loader-4.0.45.jar'
    'net\neoforged\mergetool\2.0.0\mergetool-2.0.0-api.jar'
    'com\mojang\authlib\6.0.54\authlib-6.0.54.jar'
    'com\mojang\brigadier\1.3.10\brigadier-1.3.10.jar'
    'com\mojang\datafixerupper\8.0.16\datafixerupper-8.0.16.jar'
    'com\google\guava\guava\32.1.2-jre\guava-32.1.2-jre.jar'
    'io\netty\netty-common\4.1.97.Final\netty-common-4.1.97.Final.jar'
    'io\netty\netty-transport\4.1.97.Final\netty-transport-4.1.97.Final.jar'
    'org\slf4j\slf4j-api\2.0.9\slf4j-api-2.0.9.jar'
)
$librariesList = foreach ($path in $paths) {
    (Get-Item -LiteralPath (Join-Path $Libraries $path)).FullName
}
$resources = Join-Path $PSScriptRoot 'src\main\resources'
$metadata = Get-Content -Raw -LiteralPath "$resources\META-INF\neoforge.mods.toml"
if ($metadata -notmatch '(?m)^version="([0-9A-Za-z.-]+)"') { throw 'Missing SvoObserve version' }
$target = Join-Path $PSScriptRoot "build\svoobserve-$($Matches[1])-1.21.1-neoforge.jar"
$temp = Join-Path $PSScriptRoot ("build\classes-" + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $temp -Force
try {
    $sources = (Get-ChildItem -LiteralPath "$PSScriptRoot\src\main\java" -Recurse -File -Filter '*.java').FullName
    & javac -proc:none --release 21 -encoding UTF-8 -classpath ($librariesList -join ';') -d $temp @sources
    if ($LASTEXITCODE -ne 0) { throw 'SvoObserve compilation failed' }
    if ($Test) {
        $testSources = @((Get-ChildItem -LiteralPath "$PSScriptRoot\src\test\java" -Recurse -File -Filter '*.java').FullName)
        $testClasses = New-Item -ItemType Directory -Path "$temp-test"
        & javac -proc:none --release 21 -encoding UTF-8 -classpath $temp -d $testClasses.FullName @testSources
        if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
        & java -Xmx96m -classpath "$temp;$($testClasses.FullName)" ru.lavafrai.svocraft.observe.MonitorTest
        if ($LASTEXITCODE -ne 0) { throw 'SvoObserve tests failed' }
    }
    & jar --create --file $target --date=2026-01-01T00:00:00Z -C $temp . -C $resources .
    if ($LASTEXITCODE -ne 0) { throw 'SvoObserve packaging failed' }
    Get-FileHash -LiteralPath $target -Algorithm SHA256 | Format-List Path,Hash
} finally {
    $base = (Resolve-Path -LiteralPath "$PSScriptRoot\build").Path
    foreach ($stage in @($temp, "$temp-test")) {
        if (!(Test-Path -LiteralPath $stage)) { continue }
        $resolved = (Resolve-Path -LiteralPath $stage).Path
        if ((Split-Path -Parent $resolved) -eq $base -and (Split-Path -Leaf $resolved) -match '^classes-[a-f0-9]{32}(-test)?$') {
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
}
