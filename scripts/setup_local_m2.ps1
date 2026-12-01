$ErrorActionPreference = "Stop"
$cacheRoot = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1"
$projectRoot = Split-Path -Parent $PSScriptRoot
$destRoot = Join-Path $projectRoot ".gradle_home\local-m2"

if (-not (Test-Path $cacheRoot)) {
    Write-Host "No global Gradle cache found at $cacheRoot; skipping local-m2 mirror."
    exit 0
}

New-Item -ItemType Directory -Force $destRoot | Out-Null
$count = 0
$aliasCount = 0
$pomCount = 0
$kmpBridgeCount = 0

Get-ChildItem -Path $cacheRoot -Directory | ForEach-Object {
    $groupDir = $_
    $groupName = $groupDir.Name
    $groupPath = $groupName -replace '\.', '\'
    Get-ChildItem -Path $groupDir.FullName -Directory | ForEach-Object {
        $artifactDir = $_
        $artifactName = $artifactDir.Name
        Get-ChildItem -Path $artifactDir.FullName -Directory | ForEach-Object {
            $versionDir = $_
            $versionName = $versionDir.Name
            $targetDir = Join-Path $destRoot "$groupPath\$artifactName\$versionName"
            New-Item -ItemType Directory -Force $targetDir | Out-Null
            Get-ChildItem -Path $versionDir.FullName -Recurse -File | ForEach-Object {
                $srcFile = $_.FullName
                $dstFile = Join-Path $targetDir $_.Name
                if (-not (Test-Path $dstFile)) {
                    try {
                        New-Item -ItemType HardLink -Path $dstFile -Target $srcFile -ErrorAction Stop | Out-Null
                    } catch {
                        Copy-Item -Path $srcFile -Destination $dstFile -Force
                    }
                    $count++
                }
            }

            # Ensure canonical Maven filename <artifact>-<version>.aar / .jar exists when KMP stored variant name (e.g. material3.aar)
            $canonicalAar = Join-Path $targetDir "$artifactName-$versionName.aar"
            if (-not (Test-Path $canonicalAar)) {
                $anyAar = Get-ChildItem -Path $targetDir -Filter "*.aar" -File |
                    Where-Object { $_.Name -notmatch "-(sources|javadoc)\.aar$" } |
                    Select-Object -First 1
                if ($null -ne $anyAar) {
                    try {
                        New-Item -ItemType HardLink -Path $canonicalAar -Target $anyAar.FullName -ErrorAction Stop | Out-Null
                    } catch {
                        Copy-Item -Path $anyAar.FullName -Destination $canonicalAar -Force
                    }
                    $aliasCount++
                }
            }

            $canonicalJar = Join-Path $targetDir "$artifactName-$versionName.jar"
            if (-not (Test-Path $canonicalJar) -and -not (Test-Path $canonicalAar)) {
                $anyJar = Get-ChildItem -Path $targetDir -Filter "*.jar" -File |
                    Where-Object { $_.Name -notmatch "-(sources|javadoc|samples)\.jar$" } |
                    Select-Object -First 1
                if ($null -ne $anyJar) {
                    try {
                        New-Item -ItemType HardLink -Path $canonicalJar -Target $anyJar.FullName -ErrorAction Stop | Out-Null
                    } catch {
                        Copy-Item -Path $anyJar.FullName -Destination $canonicalJar -Force
                    }
                    $aliasCount++
                }
            }

            # Also inspect .module file for any explicit "url": "..." filenames and ensure they exist
            $moduleFile = Join-Path $targetDir "$artifactName-$versionName.module"
            if (Test-Path $moduleFile) {
                $modText = Get-Content -Raw -Path $moduleFile
                $urlMatches = [regex]::Matches($modText, '"url"\s*:\s*"([^"]+)"')
                foreach ($m in $urlMatches) {
                    $urlName = $m.Groups[1].Value
                    if ($urlName -notmatch "/" -and ($urlName.EndsWith(".aar") -or $urlName.EndsWith(".jar"))) {
                        $expectedUrlPath = Join-Path $targetDir $urlName
                        if (-not (Test-Path $expectedUrlPath)) {
                            $srcCandidate = if ($urlName.EndsWith(".aar")) { $canonicalAar } else { $canonicalJar }
                            if (Test-Path $srcCandidate) {
                                Copy-Item -Path $srcCandidate -Destination $expectedUrlPath -Force
                                $aliasCount++
                            }
                        }
                    }
                }
            }

            $expectedPom = Join-Path $targetDir "$artifactName-$versionName.pom"
            if (-not (Test-Path $expectedPom)) {
                $hasAar = Test-Path $canonicalAar
                $hasJar = Test-Path $canonicalJar
                if ($hasAar -or $hasJar) {
                    $pkg = if ($hasAar) { "aar" } else { "jar" }
                    $pomXml = @"
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>$groupName</groupId>
  <artifactId>$artifactName</artifactId>
  <version>$versionName</version>
  <packaging>$pkg</packaging>
</project>
"@
                    Set-Content -Path $expectedPom -Value $pomXml -Encoding UTF8
                    $pomCount++
                }
            }

            # Synthesize Kotlin Multiplatform umbrella POM (<base>) when <base>-jvm exists without <base>
            if ($artifactName.EndsWith("-jvm")) {
                $baseArtifact = $artifactName.Substring(0, $artifactName.Length - 4)
                $baseDir = Join-Path $destRoot "$groupPath\$baseArtifact\$versionName"
                $basePom = Join-Path $baseDir "$baseArtifact-$versionName.pom"
                if (-not (Test-Path $basePom)) {
                    New-Item -ItemType Directory -Force $baseDir | Out-Null
                    $bridgeXml = @"
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>$groupName</groupId>
  <artifactId>$baseArtifact</artifactId>
  <version>$versionName</version>
  <packaging>pom</packaging>
  <dependencies>
    <dependency>
      <groupId>$groupName</groupId>
      <artifactId>$artifactName</artifactId>
      <version>$versionName</version>
      <scope>compile</scope>
    </dependency>
  </dependencies>
</project>
"@
                    Set-Content -Path $basePom -Value $bridgeXml -Encoding UTF8
                    $kmpBridgeCount++
                }
            }
        }
    }
}

Write-Host "Mirrored $count files, created $aliasCount canonical AAR/JAR aliases, $pomCount POMs, $kmpBridgeCount KMP bridges in $destRoot"
