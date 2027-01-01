$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$build = "$root\build"
if (!(Test-Path -LiteralPath "$build\game\.compiled")) { throw 'Build game first with .\build.ps1 -Module game' }
$compiler = (Get-ChildItem "$build\deps\compiler" -Filter '*.jar').FullName -join ';'
$stdlib = (Get-ChildItem "$build\deps\kff" -Filter 'kotlin-stdlib-*.jar').FullName -join ';'
$cp = "$build\game;$stdlib"
$target = "$build\compass-tests"
$layout = "$root\game\src\main\kotlin\ru\lavafrai\svogame\gameMod\common\client\compass\CompassLayout.kt"
& java -XX:ActiveProcessorCount=4 -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 21 -classpath $cp -d $target $layout "$PSScriptRoot\logic\CompassRulesTest.kt"
if ($LASTEXITCODE) {throw 'Compass test compilation failed'}
& java -cp "$target;$cp" dev.svocraft.test.CompassRulesTestKt
if ($LASTEXITCODE) {throw 'Compass checks failed'}
