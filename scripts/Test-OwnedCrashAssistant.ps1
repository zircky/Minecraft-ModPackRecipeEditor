param(
  [Parameter(Mandatory)] [string]$GameDirectory,
  [Parameter(Mandatory)] [int[]]$OwnedMinecraftProcessIds,
  [Parameter(Mandatory)] [datetime]$LaunchStarted,
  [Parameter(Mandatory)] [string]$ExpectedAppSha256,
  [Parameter(Mandatory)] [Microsoft.Management.Infrastructure.CimInstance]$Process
)

# Crash Assistant may have an intermediate launcher, so its immediate parent can already be gone.
if ($Process.Name -ne 'javaw.exe' -or $Process.CreationDate -lt $LaunchStarted -or
    [string]::IsNullOrWhiteSpace($Process.CommandLine)) { return $false }

$entryPoint = '(?i)(?:^|\s|\x22)dev\.kostromdan\.mods\.crash_assistant\.app\.class_loading\.Boot(?:$|\s|\x22)'
if ($Process.CommandLine -notmatch $entryPoint) { return $false }
$classpath = [regex]::Match($Process.CommandLine, '(?i)(?:^|\s)-(?:cp|classpath)\s+(?:"([^"]+)"|(\S+))')
if (!$classpath.Success) { return $false }

foreach ($path in ($classpath.Groups[1].Value + $classpath.Groups[2].Value).Split(';')) {
  $appName = [regex]::Match((Split-Path $path -Leaf), '^(\d+)_\d+_app\.jar$')
  if (!$appName.Success -or $OwnedMinecraftProcessIds -notcontains [int]$appName.Groups[1].Value) { continue }
  $app = if ([IO.Path]::IsPathFullyQualified($path)) { $path } else { Join-Path $GameDirectory $path }
  if ((Test-Path -LiteralPath $app -PathType Leaf) -and
      (Get-FileHash -LiteralPath $app -Algorithm SHA256).Hash -eq $ExpectedAppSha256) { return $true }
}
return $false
