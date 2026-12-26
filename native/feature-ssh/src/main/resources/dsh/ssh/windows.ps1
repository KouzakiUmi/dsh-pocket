$ProgressPreference = 'SilentlyContinue'
try {
  $script = (@($input) -join '').Trim()
  $path = @($env:PATH -split ';' | ForEach-Object { $_.Trim().Trim('"').TrimEnd('\') } | Where-Object { $_ })
  $roots = @(
    [Microsoft.Win32.Registry]::GetValue('HKEY_LOCAL_MACHINE\SOFTWARE\GitForWindows', 'InstallPath', $null)
    [Microsoft.Win32.Registry]::GetValue('HKEY_CURRENT_USER\SOFTWARE\GitForWindows', 'InstallPath', $null)
  )
  foreach ($dir in $path) {
    if ([IO.File]::Exists("$dir\git.exe")) {
      $up = [IO.Path]::GetDirectoryName($dir)
      $roots += $up, [IO.Path]::GetDirectoryName($up)
    }
  }
  $roots += "$env:ProgramFiles\Git", "${env:ProgramFiles(x86)}\Git", "$env:LOCALAPPDATA\Programs\Git"
  $candidates = @(foreach ($root in $roots) { if ($root) { "$root\bin\bash.exe"; "$root\usr\bin\bash.exe" } })
  $candidates += @(foreach ($dir in $path) { if ($dir -notmatch '\\(System32|SysWOW64|Sysnative|WindowsApps)$') { "$dir\bash.exe" } })
  $bash = $null
  foreach ($candidate in $candidates) { if ([IO.File]::Exists($candidate)) { $bash = $candidate; break } }
  if (-not $bash) {
    [Console]::Error.WriteLine('DSH Go found no Git Bash on this Windows host. Install Git for Windows: https://git-scm.com/download/win')
    exit 127
  }
  $start = New-Object Diagnostics.ProcessStartInfo $bash, '-l -c "source <(printenv DSHAPP_SCRIPT | base64 -d)"'
  $start.UseShellExecute = $false
  $start.EnvironmentVariables['DSHAPP_SCRIPT'] = $script
  $child = [Diagnostics.Process]::Start($start)
  $child.WaitForExit()
  exit $child.ExitCode
} catch {
  [Console]::Error.WriteLine("DSH Go could not start Git Bash: $_")
  exit 1
}
