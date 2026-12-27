$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$build = "$root\build"
$deps = "$build\deps"
$target = "$build\map-contour-tests"
$compiler = (Get-ChildItem "$deps\compiler" -Filter '*.jar').FullName -join ';'
$libs = (Get-ChildItem "$deps\kff","$deps\runtime" -Filter '*.jar' | Where-Object Name -Match '^(kotlin-stdlib-|kotlinx-serialization-|kotlinx-datetime-)').FullName
$cp = @("$build\runtime", "$build\game") + $libs -join ';'
& java -XX:ActiveProcessorCount=4 -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 21 "-Xfriend-paths=$build\game" -classpath $cp -d $target "$PSScriptRoot\logic\BoundaryContoursTest.kt"
if ($LASTEXITCODE) {throw 'Boundary test compilation failed'}
& java -cp "$target;$cp" dev.svocraft.test.BoundaryContoursTestKt
if ($LASTEXITCODE) {throw 'Boundary checks failed'}
