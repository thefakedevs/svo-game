$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$build=Join-Path $root 'build'
$jar=Join-Path $build 'svolobby-1.0.3-1.21.1-neoforge.jar'
$vanilla=Join-Path $env:APPDATA 'PrismLauncher/libraries/com/mojang/minecraft/1.21.1/minecraft-1.21.1-client.jar'
$cp=(Get-Content -LiteralPath "$build/cp.args")[1].Trim('"')
$check=Join-Path $build 'test'
[void][IO.Directory]::CreateDirectory($check)
$argfile=Join-Path $check 'test.args'
[IO.File]::WriteAllLines($argfile,@('"-classpath"',('"'+(($check,$jar,$cp,$vanilla -join ';').Replace('\','/'))+'"')),[Text.UTF8Encoding]::new($false))
Push-Location $check
try {
 & javac --release 21 -encoding UTF-8 -proc:none "@$argfile" -d . "$root/src/test/java/dev/svolobby/LobbyTest.java"
 if($LASTEXITCODE){throw 'Test compilation failed'}
 & java '-Djava.awt.headless=true' "@$argfile" dev.svolobby.LobbyTest
 if($LASTEXITCODE){throw 'Lobby verification failed'}
}finally{Pop-Location}
