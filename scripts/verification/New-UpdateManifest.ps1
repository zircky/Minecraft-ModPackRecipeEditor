param(
    [Parameter(Mandatory)][string]$ArtifactDirectory,
    [Parameter(Mandatory)][string]$ReleaseTag
)
$ErrorActionPreference = 'Stop'
$resolved = (Resolve-Path -LiteralPath $ArtifactDirectory).ProviderPath
$release = Get-Content -LiteralPath (Join-Path $resolved 'release-manifest.json') -Raw -Encoding UTF8 | ConvertFrom-Json
if ($ReleaseTag -cne $release.version -and $ReleaseTag -cne ('v' + $release.version)) {
    throw 'The release tag must match the application version'
}

function Asset([string]$Name, [string]$Kind, [System.Collections.IDictionary]$Metadata) {
    if ($Name -notmatch '^[A-Za-z0-9_.+-]+$') { throw "Invalid artifact filename $Name" }
    $file = Get-Item -LiteralPath (Join-Path $resolved $Name)
    $checksum = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $recorded = @($release.artifacts | Where-Object name -CEQ $Name)
    if ($recorded.Count -ne 1 -or $recorded[0].sha256 -cne $checksum -or $recorded[0].bytes -ne $file.Length) {
        throw "Release manifest mismatch for $Name"
    }
    $result = [ordered]@{
        name = $Name; kind = $Kind; bytes = $file.Length; sha256 = $checksum
        url = 'https://github.com/zircky/Minecraft-ModPackRecipeEditor/releases/download/{0}/{1}' -f
            [Uri]::EscapeDataString($ReleaseTag), [Uri]::EscapeDataString($Name)
    }
    foreach ($key in $Metadata.Keys) { $result[$key] = $Metadata[$key] }
    $result
}

$stem = 'MinecraftRecipeEditor-' + $release.version
$windows = @{ platform = 'windows-x64'; windowsVersion = $release.nativeWindowsVersion }
$artifacts = @(
    Asset "$stem-Setup.exe" 'EXE' $windows
    Asset "$stem.msi" 'MSI' $windows
    Asset "$stem-Portable.zip" 'PORTABLE' $windows
)
foreach ($companion in $release.companions) {
    $forge = $companion.loader -ceq 'FORGE'
    if (-not $forge -and $companion.loader -cne 'NEOFORGE') { throw 'Unknown Companion loader' }
    $loader = $companion.loader.ToLowerInvariant()
    $name = "mre_companion-$loader-$($companion.minecraft)-$($companion.version).jar"
    $capabilities = if ($forge) { @('materials-v1', 'resource-visuals-v1') }
        else { @('snapshot-v1', 'registries-v1', 'recipes-v1', 'recipe-types-v1', 'tags-v1') }
    $artifacts += Asset $name 'COMPANION' @{
        version = $companion.version; minecraft = $companion.minecraft; loader = $companion.loader
        loaderPrefix = $companion.loaderRange.Replace('x','')
        loaderMinimum = if ($forge) { '47.0.0' } else { '21.1.268' }
        minProtocol = $release.protocolVersion; maxProtocol = $release.protocolVersion
        capabilities = $capabilities
    }
}
if ($artifacts.Count -ne 5) { throw 'Expected three desktop and two Companion artifacts' }
$channel = if ($release.version.Split('+')[0].Contains('-')) { 'PREVIEW' } else { 'STABLE' }
$manifest = [ordered]@{ schemaVersion = 1; version = $release.version; channel = $channel; artifacts = $artifacts }
$output = Join-Path $resolved 'update-manifest.json'
[IO.File]::WriteAllText($output, ($manifest | ConvertTo-Json -Depth 8) + [Environment]::NewLine, [Text.UTF8Encoding]::new($false))
