param(
    [string] $Prism = (Join-Path $env:APPDATA 'PrismLauncher'),
    [string] $Mods = (Join-Path $Prism 'instances\1.21.1\minecraft\mods'),
    [string] $Compat = (Join-Path $PSScriptRoot '..\build\svomcspcompat-0.1.2-1.21.1-neoforge.jar')
)
$ErrorActionPreference='Stop'
$lib=Join-Path $Prism 'libraries'
$out=(New-Item -ItemType Directory -Force (Join-Path $PSScriptRoot '..\build\linkage')).FullName
$mcsp=(Get-Item -LiteralPath "$Mods\MCSP-1.21.1-V1.0.10.jar").FullName
$sbw=(Get-Item -LiteralPath "$Mods\superbwarfare-0.8.9.2-hotfix-mc1.21.1-e0c2b27f.jar").FullName
$gecko=(Get-Item -LiteralPath "$Mods\geckolib-neoforge-1.21.1-4.9.2.jar").FullName
$compatJar=(Get-Item -LiteralPath $Compat).FullName
$nf="$lib\net\neoforged\neoforge\21.1.268"
$files = @($mcsp,$sbw,$gecko,$compatJar,
    "$nf\neoforge-21.1.268-client.jar","$nf\neoforge-21.1.268-universal.jar",
    "$lib\net\minecraft\client\1.21.1-20240808.144430\client-1.21.1-20240808.144430-srg.jar")
$files += (Get-ChildItem -LiteralPath $Mods -File -Filter '*.jar' | Where-Object Name -NotMatch '^(MCSP-|superbwarfare-|geckolib-|svomcspcompat-)').FullName
$seen=@{}
foreach ($id in 'net.neoforged\21.1.268','net.minecraft\1.21.1','org.lwjgl3\3.3.3') {
    $meta=Get-Content -LiteralPath "$Prism\meta\$id.json" -Raw | ConvertFrom-Json
    foreach ($item in $meta.libraries) {
        if ($item.name -match 'ForgeWrapper|linux|macos|windows-(x86|arm64)|java-objc-bridge') {continue}
        $g,$a,$v,$tag = $item.name.Split(':')
        $key = "$g/$a/$tag"
        if ($seen[$key]) {continue}
        $seen[$key]=$true
        $classifier = if ($tag) {"-$tag"}else{''}
        $files += (Get-Item -LiteralPath "$lib\$($g.Replace('.','\'))\$a\$v\$a-$v$classifier.jar").FullName
    }
}
# Prefer the standalone GeckoLib, Curios etc. over old nested copies in SBW.
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($container in @($sbw,"$Mods\kotlinforforge-5.13.0-all.jar","$nf\neoforge-21.1.268-universal.jar")) {
    $zip=[IO.Compression.ZipFile]::OpenRead($container)
    try {
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -notmatch '^META-INF/jarjar/(kotlin|flywheel|ponder|simplebedrockmodel|mixinextras)[a-zA-Z0-9._+-]*\.jar$') { continue }
            $dest=Join-Path $out $entry.Name
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$dest,$true)
            $files += $dest
        }
    } finally { $zip.Dispose() }
}
Get-FileHash -LiteralPath $mcsp,$sbw,$gecko,$compatJar -Algorithm SHA256 |
    ForEach-Object { "$($_.Hash)  $(Split-Path -Leaf $_.Path)" } |
    Set-Content -LiteralPath (Join-Path $out 'inputs.sha256') -Encoding ASCII
$classpath=Join-Path $out 'classpath.txt'
[IO.File]::WriteAllLines($classpath,[string[]]($files | Select-Object -Unique),[Text.UTF8Encoding]::new($false))
$asm=foreach ($name in 'asm','asm-tree','asm-analysis') { (Get-Item -LiteralPath "$lib\org\ow2\asm\$name\9.10.1\$name-9.10.1.jar").FullName }
& javac -proc:none --release 21 -encoding UTF-8 -cp ($asm -join ';') -d $out "$PSScriptRoot\McspAudit.java"
if ($LASTEXITCODE) {throw 'Failed to compile MCSP audit'}
& java '-Dfile.encoding=UTF-8' -cp ((@($out)+$asm) -join ';') McspAudit $classpath $out
if ($LASTEXITCODE) {throw 'MCSP audit findings require review'}
