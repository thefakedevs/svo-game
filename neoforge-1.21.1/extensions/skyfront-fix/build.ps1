param(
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
$sky = (Get-Item -LiteralPath (Join-Path $Mods 'skyfront-1.21.1-1.6.0.jar')).FullName
if ((Get-FileHash -LiteralPath $sky).Hash -ne 'c28c75f7202ae88064f9c88873883a7c56e8552841af2ff39074856ef0b7939d') { throw 'Expected Skyfront 1.6.0 for NeoForge 1.21.1' }
$classpath += $sky
$classpath += (Get-Item -LiteralPath (Join-Path $Mods 'geckolib-neoforge-1.21.1-4.9.2.jar')).FullName
$sources = (Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src\main\java') -Recurse -File -Filter '*.java').FullName
$resources = Join-Path $PSScriptRoot 'src\main\resources'
$classes = Join-Path $PSScriptRoot 'build\classes-0.1.2'
$target = Join-Path $PSScriptRoot 'build\svoskyfix-0.1.2-1.21.1-neoforge.jar'
New-Item -ItemType Directory -Path $classes -Force | Out-Null
& javac -proc:none --release 21 -encoding UTF-8 -classpath ($classpath -join ';') -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
& jar --create --file $target --date=2026-01-01T00:00:00Z -C $classes . -C $resources .
if ($LASTEXITCODE -ne 0) { throw 'Packaging failed' }
Get-FileHash -LiteralPath $target -Algorithm SHA256 | Format-List Path,Hash
