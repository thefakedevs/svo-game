$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$build = "$root\build"
$compiler = (Get-ChildItem "$build\deps\compiler" -Filter '*.jar').FullName -join ';'
$stdlib = (Get-ChildItem "$build\deps\kff" -Filter 'kotlin-stdlib-*.jar').FullName -join ';'
$source = "$root\metrics\src\main\kotlin\ru\lavafrai\svogame\metrics\damage\DeathReports.kt"
$target = "$build\death-reports-tests"
& java -XX:ActiveProcessorCount=4 -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 21 -classpath $stdlib -d $target $source "$PSScriptRoot\logic\DeathReportsTest.kt"
if ($LASTEXITCODE) {throw 'Death reports test compilation failed'}
& java -cp "$target;$stdlib" dev.svocraft.test.DeathReportsTestKt
if ($LASTEXITCODE) {throw 'Death reports checks failed'}
