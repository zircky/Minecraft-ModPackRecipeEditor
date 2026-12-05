param([string]$Scratch = ([IO.Path]::GetTempPath()))
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../../desktop-ui/src/main/resources/dev/recipeeditor/ui/apply-windows-update.ps1')

function Assert-Content([string]$Path, [string]$Expected) {
    if ((Get-Content -LiteralPath $Path -Raw).Trim() -cne $Expected) { throw "Unexpected content: $Path" }
}

$base = Join-Path (Resolve-Path -LiteralPath $Scratch).ProviderPath ('mre-updater-test-' + [Guid]::NewGuid())
foreach ($scenario in @('success', 'rollback')) {
    $root = Join-Path $base "$scenario/current"
    $stage = Join-Path $base "$scenario/stage"
    $backup = Join-Path $base "$scenario/backup"
    foreach ($path in @($root,$stage,$backup)) { [IO.Directory]::CreateDirectory($path) | Out-Null }
    foreach ($tree in @($root,$stage)) {
        foreach ($name in @('app','runtime')) { [IO.Directory]::CreateDirectory((Join-Path $tree $name)) | Out-Null }
        $content = if ($tree -eq $root) { 'previous' } else { 'new' }
        $content | Set-Content -LiteralPath (Join-Path $tree 'app/package.txt')
        $content | Set-Content -LiteralPath (Join-Path $tree 'runtime/release')
        $content | Set-Content -LiteralPath (Join-Path $tree 'MinecraftRecipeEditor.exe')
        '1' | Set-Content -LiteralPath (Join-Path $tree '.mre-portable')
    }
    'project' | Set-Content -LiteralPath (Join-Path $root 'my-project.json')
    $settings = Join-Path $base 'settings.json'
    'settings' | Set-Content -LiteralPath $settings
    if ($scenario -eq 'success') {
        Install-Portable $root $stage $backup { $true }
        Assert-Content (Join-Path $root 'MinecraftRecipeEditor.exe') 'new'
        Assert-Content (Join-Path $backup 'app/package.txt') 'previous'
    } else {
        try { Install-Portable $root $stage $backup { $false }; throw 'Expected startup failure' }
        catch { if ($_.Exception.Message -notlike '*exited during startup*') { throw } }
        Assert-Content (Join-Path $root 'app/package.txt') 'previous'
        Assert-Content (Join-Path $root 'runtime/release') 'previous'
        Assert-Content (Join-Path $root 'MinecraftRecipeEditor.exe') 'previous'
        Assert-Content (Join-Path $stage 'MinecraftRecipeEditor.exe') 'new'
    }
    Assert-Content (Join-Path $root 'my-project.json') 'project'
    Assert-Content $settings 'settings'
}
Write-Output "Portable swap, rollback and data preservation verified at $base"
