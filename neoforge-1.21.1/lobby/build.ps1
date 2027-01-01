$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$suite=Split-Path -Parent $root
$prism=Join-Path $env:APPDATA 'PrismLauncher'
$lib=Join-Path $prism 'libraries'
$nf=Join-Path $lib 'net/neoforged/neoforge/21.1.268'
$mc=Get-Content "$prism/meta/net.minecraft/1.21.1.json" -Raw|ConvertFrom-Json
$neo=Get-Content "$prism/meta/net.neoforged/21.1.268.json" -Raw|ConvertFrom-Json
$lwjgl=Get-Content "$prism/meta/org.lwjgl3/3.3.3.json" -Raw|ConvertFrom-Json
$paths=[ordered]@{}
foreach($item in ($neo.libraries + $mc.libraries + $lwjgl.libraries)){
 if($item.name -match 'ForgeWrapper|linux|macos|windows-(x86|arm64)|java-objc-bridge'){continue}
 $g,$a,$v,$tag=$item.name.Split(':')
 $key="$g/$a/$tag"
 if($paths.Contains($key)){continue}
 $classifier=if($tag){"-$tag"}else{''}
 $file="$lib/$($g.Replace('.','/'))/$a/$v/$a-$v$classifier.jar"
 if(!(Test-Path -LiteralPath $file)){throw "Missing $file"}
 $paths[$key]=$file
}
$cp=@("$nf/neoforge-21.1.268-client.jar","$nf/neoforge-21.1.268-universal.jar","$lib/net/minecraft/client/1.21.1-20240808.144430/client-1.21.1-20240808.144430-srg.jar")+@($paths.Values)

# Reuse the preset codec on the released 1.3.0 profile. Isolate its packages from the
# runtime and game mods so NeoForge never encounters split modules on the module path.
$build=Join-Path $root 'build'
$stage=Join-Path $build ([Guid]::NewGuid().ToString('N'))
$classes=Join-Path $stage 'classes'
$generated=Join-Path $stage 'art'
[void][IO.Directory]::CreateDirectory($classes)
[void][IO.Directory]::CreateDirectory($generated)
$utf8=[Text.UTF8Encoding]::new($false)
$shared=@(Get-ChildItem "$suite/runtime/src/main/java/ru/lavafrai/svogame/shared/pictures" -File -Filter '*.java')
$shared+=@(Get-ChildItem "$suite/game/src/main/java/ru/lavafrai/svogame/gameMod/common/client/lobby" -Recurse -File -Filter '*.java')
foreach($file in $shared){
 $content=[IO.File]::ReadAllText($file.FullName)
 $content=$content.Replace('ru.lavafrai.svogame.shared.pictures','dev.svolobby.art').Replace('ru.lavafrai.svogame.gameMod.common.client.lobby','dev.svolobby.art')
 [IO.File]::WriteAllText((Join-Path $generated $file.Name),$content,$utf8)
}
$sources=@(Get-ChildItem "$root/src/main/java" -Recurse -File -Filter '*.java')+@(Get-ChildItem $generated -File -Filter '*.java')
$argfile=Join-Path $build 'cp.args'
[IO.File]::WriteAllLines($argfile,@('"-classpath"',('"'+(($cp -join ';').Replace('\','/'))+'"')),$utf8)
& javac -proc:none --release 21 -encoding UTF-8 "@$argfile" -d $classes $sources.FullName
if($LASTEXITCODE){throw 'Compilation failed'}
$output=Join-Path $build 'svolobby-1.0.3-1.21.1-neoforge.jar'
& jar --create --file $output --date=2026-01-01T00:00:00Z -C $classes . -C "$root/src/main/resources" .
if($LASTEXITCODE){throw 'Packaging failed'}
Get-FileHash -LiteralPath $output -Algorithm SHA256 | Format-List Path,Hash
