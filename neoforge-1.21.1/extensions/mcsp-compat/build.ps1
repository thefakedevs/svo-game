param(
    [switch] $WithTests,
    [string] $Libraries = (Join-Path $env:APPDATA 'PrismLauncher\libraries'),
    [string] $Mods = (Join-Path $env:APPDATA 'PrismLauncher\instances\1.21.1\minecraft\mods')
)
$ErrorActionPreference = 'Stop'
$paths = @(
    'net\neoforged\neoforge\21.1.268\neoforge-21.1.268-client.jar'
    'net\neoforged\neoforge\21.1.268\neoforge-21.1.268-universal.jar'
    'net\minecraft\client\1.21.1-20240808.144430\client-1.21.1-20240808.144430-srg.jar'
    'net\neoforged\bus\8.0.5\bus-8.0.5.jar'
    'net\neoforged\fancymodloader\loader\4.0.45\loader-4.0.45.jar'
    'net\neoforged\mergetool\2.0.0\mergetool-2.0.0-api.jar'
    'net\fabricmc\sponge-mixin\0.16.4+mixin.0.8.7\sponge-mixin-0.16.4+mixin.0.8.7.jar'
    'com\mojang\authlib\6.0.54\authlib-6.0.54.jar'
    'com\mojang\brigadier\1.3.10\brigadier-1.3.10.jar'
    'com\mojang\datafixerupper\8.0.16\datafixerupper-8.0.16.jar'
    'com\google\guava\guava\32.1.2-jre\guava-32.1.2-jre.jar'
    'io\netty\netty-common\4.1.97.Final\netty-common-4.1.97.Final.jar'
    'io\netty\netty-buffer\4.1.97.Final\netty-buffer-4.1.97.Final.jar'
    'org\joml\joml\1.10.5\joml-1.10.5.jar'
)
$classpath = foreach ($path in $paths) {
    (Get-Item -LiteralPath (Join-Path $Libraries $path)).FullName
}
$classpath += (Get-Item -LiteralPath (Join-Path $Mods 'superbwarfare-0.8.9.2-hotfix-mc1.21.1-e0c2b27f.jar')).FullName
$classpath += (Get-Item -LiteralPath (Join-Path $Mods 'geckolib-neoforge-1.21.1-4.9.2.jar')).FullName
$mcsp = (Get-Item -LiteralPath (Join-Path $Mods 'MCSP-1.21.1-V1.0.10.jar')).FullName
if ((Get-FileHash -LiteralPath $mcsp).Hash -ne '9e2146996cfcbdb7f8f4210d4abd93f3d76b2a45999905ed865e60c7648dd2dd') { throw 'Unexpected MCSP version' }
$classpath += $mcsp
# Compile against the Kotlin runtime provided by the pack. Do not bundle a second runtime.
$kff = (Get-Item -LiteralPath (Join-Path $Mods 'kotlinforforge-5.13.0-all.jar')).FullName
$deps = New-Item -ItemType Directory -Force -Path "$PSScriptRoot\build\deps"
$stdlib = Join-Path $deps.FullName 'kotlin-stdlib-2.4.21.jar'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($kff)
try {
    $entry = $zip.GetEntry('META-INF/jarjar/kotlin-stdlib-2.4.21.jar')
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $stdlib, $true)
} finally {
    $zip.Dispose()
}
$classpath += $stdlib
function Build-McspJar([string]$SourceRoot, [string]$target) {
    $sources = @((Get-ChildItem -LiteralPath "$SourceRoot\java" -Recurse -File -Filter '*.java' | Sort-Object FullName).FullName)
    $resources = Join-Path $SourceRoot 'resources'
    $classes = Join-Path $PSScriptRoot ('build\classes-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $classes -Force | Out-Null
    & javac -proc:none --release 21 -encoding UTF-8 -classpath ($classpath -join ';') -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
    & jar --create --file $target --date=2026-01-01T00:00:00Z -C $classes . -C $resources .
    if ($LASTEXITCODE -ne 0) { throw 'Packaging failed' }
    Get-FileHash -LiteralPath $target -Algorithm SHA256 | Format-List Path,Hash
}
Build-McspJar "$PSScriptRoot\src\main" "$PSScriptRoot\build\svomcspcompat-0.1.2-1.21.1-neoforge.jar"
if ($WithTests) {
    Build-McspJar "$PSScriptRoot\test\src\main" "$PSScriptRoot\build\mcsp-probe.jar"
}
