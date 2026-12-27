param(
    [string] $Prism = (Join-Path $env:APPDATA 'PrismLauncher'),
    [string] $Mods = (Join-Path $Prism 'instances\1.21.1\minecraft\mods'),
    [switch] $Bounds,
    [switch] $Trigger,
    [switch] $TriggerBases,
    [switch] $TriggerViews,
    [switch] $ShopTooltips,
    [switch] $Effects,
    [switch] $NightWall,
    [switch] $SkyfrontProtection,
    [ValidateRange(2,32)][int] $RenderDistance = 12,
    [string] $EntryJar,
    [string] $AuditGuns,
    [ValidatePattern('^[a-z0-9][a-z0-9_-]{0,40}$')][string] $Variant
)
# Isolated demo with no account, saves, options or instance config inherited.
if ($NightWall) { $Effects = $true }
if ($Effects) {
    if (!$Variant) { throw 'Effects need a separate -Variant to preserve the HUD matrix.' }
    $TriggerViews = $true
}
$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
if (@($Trigger,$TriggerBases,$TriggerViews,$Bounds,$ShopTooltips,[bool]$AuditGuns).Where({ $_ }).Count -gt 1) { throw 'Choose a single scenario' }
if ($SkyfrontProtection -and ($Trigger -or $TriggerBases -or $TriggerViews -or $Bounds -or $ShopTooltips -or $AuditGuns)) {
    throw 'Skyfront protection uses the standard match demo'
}
$work = if ($TriggerViews) { "$root\build\demo-trigger-views" } elseif ($TriggerBases) { "$root\build\demo-trigger-bases" } elseif ($Trigger) { "$root\build\demo-trigger" } elseif ($AuditGuns) { "$root\build\demo-audit-ready" } elseif ($Bounds) { "$root\build\demo-zone-live" } else { "$root\build\demo-bounds" }
if ($ShopTooltips) { $work = "$root\build\demo-shop-tooltips" }
if ($Variant) { $work += "-$Variant" }
$probe = 'suite-probe.jar'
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
# Exercise the compiled HUD defaults on every run, even after switching layouts in another probe.
$clientConfig = Join-Path $work 'config\svo-trigger-client.toml'
if (Test-Path -LiteralPath $clientConfig) {
    Set-Content -LiteralPath $clientConfig -Value '# New disposable HUD profile' -Encoding ASCII
}
$runtime = (Get-ChildItem -LiteralPath $Mods -File -Filter '*.jar' | Where-Object Name -NotMatch '^(svoruntime|svocraft|metrics|svoshop|svoentry)-')
if ($EntryJar) {
    if ((!$TriggerViews -and !$ShopTooltips) -or !$Variant) { throw 'Entry graphics checks require a separate named demo' }
    $runtime = @($runtime) + @(Get-Item -LiteralPath $EntryJar)
}
$suite = @('svoruntime','svocraft','metrics','svoshop')
$expected = @($runtime.Name) + @($suite | ForEach-Object {"$_.jar"}) + @($probe)
$stale = Get-ChildItem -LiteralPath "$work\mods" -Filter '*.jar' -File | Where-Object Name -NotIn $expected
if ($stale) { throw "Stale mod in the disposable demo folder. Move $work before starting another profile." }
foreach ($mod in $runtime) {
    $dest = "$work\mods\$($mod.Name)"
    if (!(Test-Path -LiteralPath $dest) -or ((Get-FileHash -LiteralPath $dest).Hash -ne (Get-FileHash -LiteralPath $mod.FullName).Hash)) {
        Copy-Item -LiteralPath $mod.FullName -Destination $dest -Force
    }
}
$artifacts = & python "$root\mod_artifacts.py" | ConvertFrom-Json
if ($LASTEXITCODE -ne 0) { throw 'Unable to resolve suite dependencies' }
foreach ($id in $suite) {
    Copy-Item -LiteralPath $artifacts.$id -Destination "$work\mods\$id.jar" -Force
}
$vehicles = 'kubejs\data\mcsp\sbw\vehicles'
$null = New-Item -ItemType Directory -Force "$work\$vehicles"
foreach ($file in 'm1a2.json','m1a2_sep.json','m1a2_sand.json','m1a2_sep_sand.json') {
    Copy-Item -LiteralPath "$(Split-Path $Mods)\$vehicles\$file" -Destination "$work\$vehicles" -Force
}
Copy-Item -LiteralPath "$root\build\$probe" -Destination "$work\mods\$probe" -Force
$distance = if ($TriggerViews) { $RenderDistance } else { 3 }
@"
version:3955
lang:ru_ru
guiScale:2
renderDistance:$distance
simulationDistance:5
pauseOnLostFocus:false
tutorialStep:none
onboardAccessibility:false
soundCategory_master:0.0
maxFps:60
enableVsync:false
"@ | Set-Content -LiteralPath "$work\options.txt" -Encoding ASCII
$width, $height = '1280','720'
if ($TriggerViews) { $width, $height = '1920','1080' }
if ($Effects) { $width, $height = '1280','720' }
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
$cli = @('-Xms512m','-Xmx4900m','-XX:ActiveProcessorCount=6','-Dsvo.suite.test=true','-Dfile.encoding=UTF-8') + $jvm +
    @('-cp',($paths.Values -join ';'),$meta.mainClass,'--username','SvoPackDemo','--version','1.21.1','--gameDir',$work,
    '--assetsDir',"$Prism\assets",'--assetIndex',$mc.assetIndex.id,'--uuid','68a38f77e1b74c51b5982c26292c6ac2',
    '--accessToken','0','--userType','legacy','--versionType','release','--demo','--width',$width,'--height',$height,
    '--fml.neoForgeVersion','21.1.268','--fml.fmlVersion','4.0.45','--fml.mcVersion','1.21.1',
    '--fml.neoFormVersion','20240808.144430','--launchTarget','forgeclient')
if ($TriggerViews) {
    $cli = @('-Dsvo.suite.views=true') + $cli
    if ($Effects) { $cli = @('-Dsvo.suite.effects=true') + $cli }
    if ($NightWall) { $cli = @('-Dsvo.suite.nightWall=true') + $cli }
    $cfg = Get-Content "$root\docs\trigger-server.example.json" -Raw | ConvertFrom-Json
    $cfg.trigger.timeoutSeconds = 910
    $cfg | Add-Member -NotePropertyName disableTestModeLoginMessage -NotePropertyValue $true
    $cfg | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath "$work\svo_game_config.json" -Encoding ASCII
}
if ($Trigger) {
    $cli = @('-Dsvo.suite.trigger=true') + $cli
    $cfg = Get-Content "$root\docs\trigger-server.example.json" -Raw | ConvertFrom-Json
    $cfg.trigger.preparationSeconds = 120
    $cfg.trigger.timeoutSeconds = 180
    $cfg.trigger.scoreLimit = 15
    $cfg | Add-Member -NotePropertyName disableTestModeLoginMessage -NotePropertyValue $true
    $cfg | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath "$work\svo_game_config.json" -Encoding ASCII
}
if ($TriggerBases) {
    $cli = @('-Dsvo.suite.bases=true') + $cli
    $cfg = Get-Content "$root\docs\trigger-server.example.json" -Raw | ConvertFrom-Json
    $cfg | Add-Member -NotePropertyName disableTestModeLoginMessage -NotePropertyValue $true
    $cfg | Add-Member -NotePropertyName ctf -NotePropertyValue @{ outOfBoundsSeconds = 2 }
    $cfg | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath "$work\svo_game_config.json" -Encoding ASCII
    $map = Get-Content "$root\docs\mapinfo-trigger.example.json" -Raw | ConvertFrom-Json
    foreach ($side in 'blue','red','green') { $map.trigger.spawns.$side.y = -60 }
    $map | ConvertTo-Json -Depth 15 | Set-Content -LiteralPath "$work\mapinfo.json" -Encoding ASCII
}
if ($ShopTooltips) {
    Copy-Item -LiteralPath "$root\deploy\shop\svo_void\svoshop.json" -Destination "$work\tooltip-catalog.json" -Force
    $cli = @('-Dsvo.suite.shopTooltips=true') + $cli
}
if ($Bounds) { $cli = @('-Dsvo.suite.bounds=true') + $cli }
if ($AuditGuns) {
    if ($Bounds) { throw 'Choose a single scenario' }
    Copy-Item -LiteralPath $AuditGuns -Destination "$work\legacy-guns.tsv" -Force
    $cli = @('-Dsvo.suite.audit=true') + $cli
}
$cli | ForEach-Object {'"'+$_.Replace('\','/')+'"'} | Set-Content -LiteralPath "$work\launch.args" -Encoding ASCII
$proc = Start-Process -FilePath 'java' -ArgumentList ('"@' + $work + '\launch.args"') -WorkingDirectory $work -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput "$work\test.out" -RedirectStandardError "$work\test.err"
$proc.Id | Set-Content "$work\game.pid"
Write-Output "Demo $($proc.Id), $($runtime.Count) existing mods. Output in $work"
$seconds = if ($TriggerViews) { 480 } else { 240 }
if (!$proc.WaitForExit($seconds * 1000)) {
    throw "Demo $($proc.Id) did not finish in $seconds seconds. See $work\test.out"
}
$result = Get-Content -LiteralPath "$work\test.out"
# NeoForge stdout capture may wrap probe markers in a Log4j source location.
$result = $result -creplace '^.*\[STDOUT/\]: \[dev\.svocraft\.test\.[^\]]+\]: (?=SUITE )',''
if ($result -match '/ERROR\].*Sodium-NvidiaWorkarounds') { throw 'The Sodium driver workaround did not load correctly.' }
$result | Where-Object { $_ -cmatch '^SUITE ' }
if ($proc.ExitCode -ne 0 -or !($result -cmatch '^SUITE DONE ')) { throw 'Demo failed to finish' }
$checks = if ($ShopTooltips) {
    'shop-tooltip-config','tooltip kit','tooltip claimed','tooltip inventory','tooltip gun',
    'shop input kit','shop input gun','shop single paid click'
} elseif ($NightWall) {
    'effects-shahed','effects-flamingo'
} elseif ($Effects) {
    'effects-rifle','effects-acog','effects-m4','effects-rpg','effects-tank','effects-gunner','effects-shahed','effects-flamingo'
} elseif ($TriggerViews) {
    'views-prep','views-early','views-final','views-matrix','views-wallet','views-return'
} elseif ($TriggerBases) {
    'trigger-base-protected','trigger-base-manual','trigger-base-forbidden','trigger-base-spectator',
    'trigger-pair','trigger-watchdog','trigger-round-reset','trigger-base-green','trigger-wallet',
    'trigger-highlight-blue','trigger-highlight-red','trigger-highlight-green',
    'trigger-preview-columns','trigger-preview-rows','trigger-preview-compact','trigger-truck','wallet-hotbar'
} elseif ($Trigger) {
    'trigger-personal-zone','trigger-prepare','trigger-roster','trigger-hud','trigger-map','trigger-money','trigger-vehicles',
    'trigger-parachute','trigger-bleeding','trigger-respawn','trigger-switch','trigger-result','trigger-cleanup',
    'trigger-item-map','trigger-map-revoked'
} elseif ($AuditGuns) {
    'shop-early','casino-early','audit-legacy','audit-switch','audit-f5','audit-revive','audit-modern'
} elseif ($Bounds) {
    'bounds-roster','bounds-hud','bounds-return','bounds-death','bounds-respawn','bounds-watchdog','bounds-transfer',
    'bounds-overlap-attack','bounds-overlap-defense','bounds-overlap-green'
} else {
    'side-contract','unified-team','map-pin-render','map-pin-fade','map','rewards','purchase','shop-live-wallet','gui','match','components','map-codec','shop-codec','map-ui','map-close','map-reopen','bounds-geometry','bounds-teams','bounds-codec','bounds-catalog','safezone'
}
foreach ($test in $checks) {
    if (!($result -cmatch ("^SUITE PASS " + $test + "( |$)"))) { throw "Missing $test result" }
}
if ($SkyfrontProtection -and !($result -cmatch '^SUITE PASS skyfront-protection$')) {
    throw 'Missing Skyfront protected-contact assertions'
}
