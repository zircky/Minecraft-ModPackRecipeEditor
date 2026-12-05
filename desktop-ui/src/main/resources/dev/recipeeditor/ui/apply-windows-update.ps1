param(
    [ValidateSet('PORTABLE', 'MSI', 'EXE')][string]$Mode,
    [int]$ParentPid,
    [string]$Launcher,
    [string]$Payload,
    [string]$Sha256,
    [string]$WindowsVersion
)

$ErrorActionPreference = 'Stop'

function Assert-OwnedPath([string]$Path) {
    $entry = Get-Item -LiteralPath $Path -Force
    if (($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw "Redirected update path: $Path"
    }
}

function Install-Portable([string]$Root, [string]$Stage, [string]$Backup, [scriptblock]$Start) {
    $owned = @('app', 'runtime', 'MinecraftRecipeEditor.exe', '.mre-portable')
    $moved = [Collections.Generic.List[string]]::new()
    $installed = [Collections.Generic.List[string]]::new()
    foreach ($name in $owned) {
        Assert-OwnedPath (Join-Path $Root $name)
        Assert-OwnedPath (Join-Path $Stage $name)
    }
    try {
        foreach ($name in $owned) {
            Move-Item -LiteralPath (Join-Path $Root $name) -Destination (Join-Path $Backup $name)
            $moved.Add($name)
        }
        foreach ($name in $owned) {
            Move-Item -LiteralPath (Join-Path $Stage $name) -Destination (Join-Path $Root $name)
            $installed.Add($name)
        }
        if (-not (& $Start)) { throw 'The replacement application exited during startup' }
        Write-Output "Previous application retained at $Backup"
    } catch {
        $failure = $_
        foreach ($name in $installed) {
            Move-Item -LiteralPath (Join-Path $Root $name) -Destination (Join-Path $Stage $name)
        }
        foreach ($name in $moved) {
            Move-Item -LiteralPath (Join-Path $Backup $name) -Destination (Join-Path $Root $name)
        }
        throw $failure
    }
}

if ($MyInvocation.InvocationName -eq '.') { return }

try {
    $root = [IO.Path]::GetDirectoryName($Launcher)
    Assert-OwnedPath $root
    Assert-OwnedPath $Launcher
    Assert-OwnedPath $Payload
    if ($Mode -eq 'PORTABLE') {
        Assert-OwnedPath (Join-Path $root '.mre-portable')
    } else {
        $key = 'HKCU:\Software\Zircky\MinecraftRecipeEditor'
        $registered = (Get-ItemProperty -LiteralPath $key -Name InstallDir).InstallDir
        if (-not [IO.Path]::GetFullPath($registered).TrimEnd('\').Equals($root, [StringComparison]::OrdinalIgnoreCase)) {
            throw 'The installed product directory does not match this launcher'
        }
    }
    [IO.File]::WriteAllText((Join-Path (Split-Path -LiteralPath $Payload) 'updater.ready'), 'ready')
    $process = Get-Process -Id $ParentPid -ErrorAction SilentlyContinue
    if ($process -and -not $process.WaitForExit(120000)) { throw 'The previous application is still running' }
    if ((Get-FileHash -LiteralPath $Payload -Algorithm SHA256).Hash -ine $Sha256) { throw 'Update SHA-256 mismatch' }
    if ($Mode -eq 'PORTABLE') {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $token = [Guid]::NewGuid().ToString('N')
        $stage = Join-Path ([IO.Path]::GetDirectoryName($root)) ".mre-stage-$token"
        $backup = Join-Path ([IO.Path]::GetDirectoryName($root)) ".mre-backup-$token"
        [IO.Directory]::CreateDirectory($stage) | Out-Null
        [IO.Directory]::CreateDirectory($backup) | Out-Null
        $zip = [IO.Compression.ZipFile]::OpenRead($Payload)
        try {
            $entries = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
            [long]$expanded = 0
            foreach ($entry in $zip.Entries) {
                $name = $entry.FullName.TrimEnd('/')
                $badPart = $name.Split('/') | Where-Object { $_ -match '[. ]$|^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\.|$)' }
                if ($name -cnotmatch '^MinecraftRecipeEditor(/[A-Za-z0-9_. ()+-]+)*$' -or $badPart) {
                    throw "Unsafe ZIP entry: $name"
                }
                if (-not $entries.Add($name)) { throw "Duplicate ZIP entry: $name" }
                $expanded += $entry.Length
                if ($expanded -gt 4000000000 -or $entries.Count -gt 25000) { throw 'Portable archive expands beyond its limit' }
            }
            [IO.Compression.ZipFileExtensions]::ExtractToDirectory($zip, $stage)
        } finally {
            $zip.Dispose()
        }
        Install-Portable $root (Join-Path $stage 'MinecraftRecipeEditor') $backup {
            $newEditor = Start-Process -FilePath $Launcher -PassThru
            -not $newEditor.WaitForExit(8000)
        }
    } else {
        if ($Mode -eq 'MSI') {
            $setup = Start-Process -FilePath (Join-Path $env:SystemRoot 'System32\msiexec.exe') -ArgumentList ('/i "{0}" /norestart' -f $Payload) -Wait -PassThru
        } else {
            $setup = Start-Process -FilePath $Payload -Wait -PassThru
        }
        if ($setup.ExitCode -in @(1641, 3010)) { Write-Output 'Windows requires a restart'; exit 0 }
        if ($setup.ExitCode -ne 0) { throw "Installer exited with code $($setup.ExitCode)" }
        $reported = (Get-Content -LiteralPath (Join-Path $root 'app/.mre-windows-version') -Raw).Trim()
        if ($reported -cne $WindowsVersion) { throw 'Installer did not register the expected Windows version' }
        Start-Process -FilePath $Launcher
    }
} catch {
    Write-Output $_
    if (-not (Get-Process -Id $ParentPid -ErrorAction SilentlyContinue) -and (Test-Path -LiteralPath $Launcher -PathType Leaf)) {
        Start-Process -FilePath $Launcher
    }
    exit 1
}
