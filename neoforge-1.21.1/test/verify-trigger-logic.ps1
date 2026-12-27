$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$build = "$root\build"
$deps = "$build\deps"
$src = "$root\game\src\main\kotlin\ru\lavafrai\svogame\gameMod\trigger"
$compiler = (Get-ChildItem "$deps\compiler" -Filter '*.jar').FullName -join ';'
$plugin = (Get-ChildItem "$deps\plugin" -Filter '*.jar').FullName
$libs = (Get-ChildItem "$deps\kff","$deps\runtime","$deps\compiler" -Filter '*.jar' | Where-Object Name -Match '^(kotlin-stdlib-|kotlinx-serialization-|kotlinx-datetime-|annotations-)').FullName
$cp = @("$build\runtime") + $libs -join ';'
$target = "$build\trigger-tests"
& java -XX:ActiveProcessorCount=4 -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 21 "-Xplugin=$plugin" -classpath $cp -d $target "$src\TriggerRound.kt" "$PSScriptRoot\logic\TriggerRulesTest.kt"
if ($LASTEXITCODE) {throw 'Trigger test compilation failed'}
& java -cp "$target;$cp" dev.svocraft.test.TriggerRulesTestKt
if ($LASTEXITCODE) {throw 'Trigger checks failed'}
