param(
    [switch] $Fleet,
    [switch] $Recheck,
    [switch] $Reload,
    [string] $Prism = (Join-Path $env:APPDATA 'PrismLauncher'),
    [string] $Mods = (Join-Path $Prism 'instances\1.21.1\minecraft\mods')
)
# Isolated demo with a new flat world and no account.
$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
if ($Fleet -and $Recheck) { throw 'Select only one scenario' }
$scenario = if ($Reload) { 'reload' } elseif ($Recheck) { 'recheck' } elseif ($Fleet) { 'fleet' } else { 'spawn' }
$work = "$root\build\audit-$scenario"
$probe = 'audit-probe.jar'
$lib = Join-Path $Prism 'libraries'
$mc = Get-Content "$Prism\meta\net.minecraft\1.21.1.json" -Raw | ConvertFrom-Json
$neo = Get-Content "$Prism\meta\net.neoforged\21.1.268.json" -Raw | ConvertFrom-Json
$lwjgl = Get-Content "$Prism\meta\org.lwjgl3\3.3.3.json" -Raw | ConvertFrom-Json
$nf = "$lib\net\neoforged\neoforge\21.1.268"
$meta = tar -xOf "$nf\neoforge-21.1.268-installer.jar" version.json | ConvertFrom-Json
if (!$meta.mainClass) { throw 'NeoForge launcher metadata missing' }
$null = New-Item -ItemType Directory -Force "$work\mods"
if (Test-Path "$work\game.pid") {
    $old = Get-Content "$work\game.pid"
    if (Get-Process -Id $old -ErrorAction SilentlyContinue) { throw "Previous test process $old still running" }
}
$runtime = (Get-ChildItem -LiteralPath $Mods -File -Filter '*.jar' | Where-Object Name -NotMatch '^svomcspcompat-')
$expected = @($runtime.Name) + @('svomcspcompat.jar',$probe)
$stale = Get-ChildItem -LiteralPath "$work\mods" -Filter '*.jar' -File | Where-Object Name -NotIn $expected
if ($stale) {
    $work = "$work-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"
    $null = New-Item -ItemType Directory -Force "$work\mods"
}
foreach ($mod in $runtime) {
    $dest = "$work\mods\$($mod.Name)"
    if (!(Test-Path -LiteralPath $dest) -or ((Get-FileHash -LiteralPath $dest).Hash -ne (Get-FileHash -LiteralPath $mod.FullName).Hash)) {
        Copy-Item -LiteralPath $mod.FullName -Destination $dest -Force
    }
}
Copy-Item -LiteralPath "$root\build\svomcspcompat-0.1.2-1.21.1-neoforge.jar" -Destination "$work\mods\svomcspcompat.jar" -Force
$vehicles = 'kubejs\data\mcsp\sbw\vehicles'
$null = New-Item -ItemType Directory -Force "$work\$vehicles"
foreach ($file in 'm1a2.json','m1a2_sep.json','m1a2_sand.json','m1a2_sep_sand.json') {
    Copy-Item -LiteralPath "$(Split-Path $Mods)\$vehicles\$file" -Destination "$work\$vehicles" -Force
}
Copy-Item -LiteralPath "$root\build\$probe" -Destination "$work\mods\$probe" -Force
# Hidden test windows must keep rendering even when the user is in another app.
$null = New-Item -ItemType Directory -Force "$work\config"
'{"enabled":false}' | Set-Content -LiteralPath "$work\config\dynamic_fps.json" -Encoding ASCII
@'
version:3955
lang:ru_ru
guiScale:2
renderDistance:3
simulationDistance:5
pauseOnLostFocus:false
tutorialStep:none
onboardAccessibility:false
soundCategory_master:0.0
maxFps:60
enableVsync:false
'@ | Set-Content -LiteralPath "$work\options.txt" -Encoding ASCII
$width, $height = '1600','900'
$paths = [ordered]@{}
foreach ($item in ($neo.libraries + $mc.libraries + $lwjgl.libraries)) {
    if ($item.name -match 'ForgeWrapper|linux|macos|windows-(x86|arm64)|java-objc-bridge') {continue}
    $g,$a,$v,$tag = $item.name.Split(':')
    $key = "$g/$a/$tag"
    if ($paths.Contains($key)) {continue}
    $classifier = if ($tag) {"-$tag"}else{''}
    $file = "$lib\$($g.Replace('.','\'))\$a\$v\$a-$v$classifier.jar"
    if (!(Test-Path -LiteralPath $file)) {throw "Missing $file"}
    $paths[$key] = $file
}
$libUnix = $lib.Replace('\','/')
$jvm = foreach ($arg in $meta.arguments.jvm) {
    $arg.Replace('${library_directory}',$libUnix).Replace('${version_name}','1.21.1').Replace('${classpath_separator}',';')
}
$cli = @('-Xms512m','-Xmx4900m','-XX:ActiveProcessorCount=6',"-Dsvo.mcsp.test=$scenario",'-Dfile.encoding=UTF-8') + $jvm +
    @('-cp',($paths.Values -join ';'),$meta.mainClass,'--username','SvoPackDemo','--version','1.21.1','--gameDir',$work,
    '--assetsDir',"$Prism\assets",'--assetIndex',$mc.assetIndex.id,'--uuid','68a38f77e1b74c51b5982c26292c6ac2',
    '--accessToken','0','--userType','legacy','--versionType','release','--demo','--width',$width,'--height',$height,
    '--fml.neoForgeVersion','21.1.268','--fml.fmlVersion','4.0.45','--fml.mcVersion','1.21.1',
    '--fml.neoFormVersion','20240808.144430','--launchTarget','forgeclient')
$cli | ForEach-Object {'"'+$_.Replace('\','/')+'"'} | Set-Content -LiteralPath "$work\launch.args" -Encoding ASCII
$proc = Start-Process -FilePath 'java' -ArgumentList '@launch.args' -WorkingDirectory $work -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput "$work\test.out" -RedirectStandardError "$work\test.err"
$proc.Id | Set-Content "$work\game.pid"
Write-Output "Demo $($proc.Id), $($runtime.Count) existing mods. Output in $work"
if (!$proc.WaitForExit(360000)) {
    throw "Demo $($proc.Id) did not finish in six minutes. See $work\test.out"
}
$result = Get-Content -LiteralPath "$work\test.out"
$result | Where-Object { $_ -cmatch '^MCSP ' }
if ($proc.ExitCode -ne 0 -or !($result -cmatch '^MCSP DONE ')) { throw 'Demo failed to finish' }
if ($Fleet -and (@($result -cmatch '^MCSP MODEL ').Count -ne 94 -or @($result -cmatch '^MCSP SHOT ').Count -ne 44 -or $result -cmatch '^MCSP MODEL .*frames=0 ')) { throw 'Check fleet coverage' }
if ($Recheck -and @($result -cmatch '^MCSP CHECK ').Count -ne 45) {throw 'Expected all 45 GunItem IDs'}
if ($scenario -eq 'spawn' -and (@($result -cmatch '^MCSP EXTRA ').Count -ne 12 -or $result -cmatch '^MCSP EXTRA .*spawned=\[\]')) { throw 'Missing item or projectile spawn' }
if ($result -cmatch '^MCSP ERROR ') { throw 'One or more registry items failed. See MCSP ERROR in test.out' }

