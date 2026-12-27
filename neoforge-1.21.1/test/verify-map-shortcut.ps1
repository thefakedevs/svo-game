$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$deps = "$root\build\deps"
$target = Join-Path $root 'build\map-shortcut-tests'
$null = New-Item $target -ItemType Directory -Force
$compiler = (Get-ChildItem "$deps\compiler" -Filter '*.jar').FullName -join ';'
$libs = (Get-ChildItem "$deps\kff" -Filter 'kotlin-stdlib*.jar').FullName -join ';'
$source = "$root\game\src\main\kotlin\ru\lavafrai\svogame\gameMod\common\client\map"
& java -XX:ActiveProcessorCount=4 -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 21 -classpath $libs -d $target "$source\MapShortcutGesture.kt" "$source\MapClickGesture.kt" "$source\TabletMotion.kt" "$PSScriptRoot\logic\MapShortcutGestureTest.kt" "$PSScriptRoot\logic\MapClickGestureTest.kt" "$PSScriptRoot\logic\TabletMotionTest.kt"
if ($LASTEXITCODE) { throw 'Map shortcut test compilation failed' }
& java -cp "$target;$libs" dev.svocraft.test.MapShortcutGestureTestKt
if ($LASTEXITCODE) { throw 'Map shortcut checks failed' }
& java -cp "$target;$libs" dev.svocraft.test.MapClickGestureTestKt
if ($LASTEXITCODE) { throw 'Map click checks failed' }
& java -cp "$target;$libs" dev.svocraft.test.TabletMotionTestKt
if ($LASTEXITCODE) { throw 'Tablet motion checks failed' }
