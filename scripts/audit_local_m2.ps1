# Lists resolved dependencies whose local-m2 metadata was synthesized by setup_local_m2.ps1
# (POM without <dependencies> and no Gradle .module file). Such artifacts silently lose their
# transitive dependencies, which can produce ClassNotFoundException at runtime on device.
param([string]$DepsFile = "deps.txt")
$projectRoot = Split-Path -Parent $PSScriptRoot
$m2 = Join-Path $projectRoot ".gradle_home\local-m2"
$coords = @{}
Get-Content $DepsFile | ForEach-Object {
    if ($_ -match '[+\\]--- ([^:\s]+):([^:\s]+):(\S+)') {
        $g = $Matches[1]; $a = $Matches[2]; $v = $Matches[3]
        if ($_ -match '-> (\S+)') { $v = $Matches[1] }
        $coords["${g}:${a}:${v}"] = $true
    }
}
foreach ($c in ($coords.Keys | Sort-Object)) {
    $g, $a, $v = $c.Split(':')
    $dir = Join-Path $m2 (($g -replace '\.', '\') + "\$a\$v")
    $module = Join-Path $dir "$a-$v.module"
    $pom = Join-Path $dir "$a-$v.pom"
    if (-not (Test-Path $module) -and (Test-Path $pom)) {
        $text = Get-Content -Raw $pom
        if ($text -notmatch '<dependencies>' -and $text -notmatch '<packaging>pom</packaging>') {
            Write-Output "SYNTHESIZED $c"
        }
    }
}
