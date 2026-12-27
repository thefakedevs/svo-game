param(
    [ValidateSet('runtime','game','metrics','shop','all','probe')][string]$Module = 'all',
    [string]$Prism = (Join-Path $env:APPDATA 'PrismLauncher'),
    [string]$Mods = (Join-Path $Prism 'instances\1.21.1\minecraft\mods'),
    [switch]$WithTests
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$build = "$root\build"
$deps = "$build\deps"
if (!(Test-Path "$deps\plugin")) { throw 'Run gradle prepareDeps first' }
if (!(Test-Path "$deps\kff\kotlin-stdlib-2.4.21.jar")) {
    $null = New-Item "$deps\kff" -ItemType Directory -Force
    tar -xf "$Mods\kotlinforforge-5.13.0-all.jar" -C "$deps\kff" --strip-components 2 META-INF/jarjar
    if ($LASTEXITCODE) {throw 'Could not extract KotlinForForge'}
}
$lib = Join-Path $Prism 'libraries'
$nf = "$lib\net\neoforged\neoforge\21.1.268"
$paths = [ordered]@{
    patched = "$nf\neoforge-21.1.268-client.jar"
    neo = "$nf\neoforge-21.1.268-universal.jar"
    vanilla = "$lib\net\minecraft\client\1.21.1-20240808.144430\client-1.21.1-20240808.144430-srg.jar"
}
foreach ($metadata in 'net.neoforged\21.1.268','net.minecraft\1.21.1','org.lwjgl3\3.3.3') {
    foreach ($item in (Get-Content "$Prism\meta\$metadata.json" -Raw | ConvertFrom-Json).libraries) {
        if ($item.name -match 'ForgeWrapper|linux|macos|windows-(x86|arm64)|java-objc-bridge') {continue}
        $g,$a,$v,$tag = $item.name.Split(':')
        $key = "$g/$a/$tag"
        if ($paths.Contains($key)) {continue}
        $classifier = if ($tag) {"-$tag"}else{''}
        $file = "$lib\$($g.Replace('.','\'))\$a\$v\$a-$v$classifier.jar"
        if (!(Test-Path -LiteralPath $file)) {throw "Missing $file"}
        $paths[$key] = $file
    }
}
$extra = Get-ChildItem "$deps\runtime","$deps\kff",$Mods -File -Filter '*.jar' | Where-Object Name -NotMatch '^(svoruntime|metrics|svocraft|svoshop)-'
$mixinExtras = 'mixinextras-neoforge-0.5.5.jar'
if (!(Test-Path -LiteralPath "$deps\$mixinExtras")) {
    tar -xf $paths.neo -C "$deps" --strip-components 2 "META-INF/jarjar/$mixinExtras"
    if ($LASTEXITCODE) {throw 'Could not extract NeoForge MixinExtras'}
}
$baseCp = @($paths.Values) + @($extra.FullName) + @("$deps\compiler\annotations-13.0.jar", "$deps\$mixinExtras")
$names = [ordered]@{runtime='svoruntime'; game='svocraft'; metrics='metrics'; shop='svoshop'; probe='suite-probe'}
$plugin = (Get-ChildItem "$deps\plugin" -Filter '*.jar').FullName
$compiler = (Get-ChildItem "$deps\compiler" -Filter '*.jar').FullName -join ';'
function Write-SuiteArgs($file,$items) {
    $lines = foreach ($val in $items) {'"' + $val.Replace('\','/') + '"'}
    [IO.File]::WriteAllLines($file,[string[]]$lines,[Text.UTF8Encoding]::new($false))
}
$modules = if ($Module -eq 'all') {@('runtime','game','metrics','shop'); if ($WithTests) {'probe'}} else {$Module}
foreach ($part in $modules) {
    $id = $names[$part]
    $log = "$build\$part.log"
    $out = "$build\$part"
    $folder = if ($part -eq 'probe') {'test'} else {$part}
    $sources = @("$root\$folder\src\main")
    $classpath = $baseCp
    foreach ($parent in $names.Keys) {
        if ($parent -eq $part) { break }
        if (Test-Path "$build\$parent\.compiled") { $classpath += "$build\$parent" }
        else { $sources += "$root\$parent\src\main" }
    }
    $cp = $classpath -join ';'
    $kt = @(Get-ChildItem $sources -File -Recurse -Filter '*.kt')
    $java = @(Get-ChildItem $sources -File -Recurse -Filter '*.java')
    $stage = "$build\stage-$part-$([Guid]::NewGuid().ToString('N'))"
    $null = New-Item $stage -ItemType Directory
    $argfile = "$build\$part.args"
    Write-Output "Compiling $id, log $log"
    if ($kt.Count) {
        $params = @('-cp',$compiler,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-jvm-target','21',"-Xplugin=$plugin",'-module-name',$id,'-classpath',$cp,'-d',$stage) + $kt.FullName
        if ($java.Count) { $params += $java.FullName }
        Write-SuiteArgs $argfile $params
        & java -XX:ActiveProcessorCount=4 -Xmx2g "@$argfile" *> $log
        if ($LASTEXITCODE) { Get-Content $log -TotalCount 20; throw "$part Kotlin errors in $log" }
    }
    if ($java.Count) {
        $params = @('-proc:none','-encoding','UTF-8','--release','21','-cp',"$stage;$cp",'-d',$stage) + $java.FullName
        Write-SuiteArgs $argfile $params
        & javac "@$argfile" *>> $log
        if ($LASTEXITCODE) { Get-Content $log -Tail 30; throw "$part Java errors in $log" }
    }
    if ($sources.Count -gt 1) { throw 'Combined diagnostic build only. Build upstream modules first.' }
    if (Test-Path $out) { Move-Item -LiteralPath $out -Destination "$stage.previous" }
    Move-Item -LiteralPath $stage -Destination $out
    New-Item "$out\.compiled" -ItemType File -Force | Out-Null
    & python "$root\package.py" $part $id
    if ($LASTEXITCODE) { throw "Packaging failed for $id" }
}
