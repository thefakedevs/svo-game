param([string]$Timeline)
$ErrorActionPreference = 'Stop'
$root = (Get-Item "$PSScriptRoot\..").FullName
$backend = (Get-Item "$root\..\..\backend\backend\src\services\metrics").FullName
$contract = "$root\build\contract"
$null = New-Item "$contract\src" -ItemType Directory -Force
Copy-Item -LiteralPath "$PSScriptRoot\contract\Cargo.toml" -Destination $contract -Force
Copy-Item -LiteralPath "$PSScriptRoot\contract\src\main.rs" -Destination "$contract\src" -Force
foreach ($file in 'model.rs','aggregation.rs','parser.rs') {
    # Omit only the OpenAPI documentation derive, keeping Rust logic unchanged.
    $source = (Get-Content "$backend\$file" -Raw).Replace(', utoipa::ToSchema','')
    [IO.File]::WriteAllText("$contract\src\$file",$source,[Text.UTF8Encoding]::new($false))
}
$both = !$Timeline
if (!$Timeline) {
    $Timeline = (Get-ChildItem "$root\build\demo-bounds\svogame_metrics" -Filter 'timeline.ndjson' -Recurse |
        Where-Object { $_.Directory.Name -ne 'nogame' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
}
if (!$Timeline) {throw 'Run verify-client.py before checking its timeline.'}
$flags = @('--manifest-path',"$contract\Cargo.toml",'--target-dir',"$contract\target",'--quiet','--offline')
cargo test @flags
if ($LASTEXITCODE) {throw 'Backend parser regression tests failed'}
cargo run @flags -- $Timeline
if ($LASTEXITCODE) {throw 'Timeline was not accepted'}
if ($both) {
    $trigger = (Get-ChildItem "$root\build\demo-trigger\svogame_metrics" -Filter 'timeline.ndjson' -Recurse |
        Where-Object { $_.Directory.Name -ne 'nogame' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
    if (!$trigger) {throw 'Run verify-client.py -Trigger first.'}
    cargo run @flags -- $trigger
    if ($LASTEXITCODE) {throw 'Trigger timeline was not accepted'}
}
