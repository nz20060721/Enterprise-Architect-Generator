[CmdletBinding()]
param(
    [string]$EA12Path,
    [string]$EA17Path,
    [switch]$Preflight,
    [switch]$SkipDiagramImages,
    [Alias('Format')][ValidateSet('all','eap','qea','qeax')][string]$SelectedFormat = 'all',
    [ValidateRange(30,900)][int]$TimeoutSeconds = 180
)

# Run this in the normal Windows user session, not inside an agent sandbox.
# Never use an original user project, stop an existing EA process, or change COM registration.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$fixtureDir = Join-Path $root 'build\client-acceptance-fixtures'
$resultsDir = Join-Path $root 'build\client-acceptance-results'
$worker = Join-Path $PSScriptRoot 'ea_client_acceptance_worker.ps1'
$runId = (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '-' + ([guid]::NewGuid().ToString('N').Substring(0,8))
if ($Preflight) { $runId = 'preflight-' + $runId }
$runDir = Join-Path $resultsDir $runId
New-Item -ItemType Directory -Path $runDir -Force | Out-Null
$reportStem = if ($SelectedFormat -eq 'all') {'EA12-EA17-acceptance'} elseif ($SelectedFormat -eq 'eap') {'EA12-acceptance'} else {"EA17-$SelectedFormat-acceptance"}
$reportPath = Join-Path $runDir ($reportStem + '.md')
$jsonPath = Join-Path $runDir ($reportStem + '.json')
$started = Get-Date
$cases = @(
    [pscustomobject]@{format='eap'; client='EA 12'; major=12; bits=32; expectedVersion='12.0.0.1209'; sha256='15F283073EEACFC1382365909C470C28C691042AE4AB4DD676507832E870468E'},
    [pscustomobject]@{format='qea'; client='EA 17'; major=17; bits=64; expectedVersion='17.2.0.1721'; sha256='93EE5ACCBE0F1ACAA58E7A396A3DF0F9A8F53859A87C38703A3DCF304F7ACAB8'},
    [pscustomobject]@{format='qeax'; client='EA 17'; major=17; bits=64; expectedVersion='17.2.0.1721'; sha256='A732121B4F96F1A48D903F24382A18F09959379406B1FDB541970D4C4F665469'}
)
if ($SelectedFormat -ne 'all') {$cases = @($cases | Where-Object {$_.format -eq $SelectedFormat})}

function Read-Executable([string]$Path) {
    $file = Get-Item -LiteralPath $Path -ErrorAction Stop
    if ($file.PSIsContainer -or $file.Name -ine 'EA.exe') { throw 'Not an EA.exe executable.' }
    $stream = [IO.File]::Open($file.FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    $reader = New-Object IO.BinaryReader($stream)
    try {
        if ($reader.ReadUInt16() -ne 0x5a4d) { throw 'Invalid PE image.' }
        $stream.Position = 0x3c; $stream.Position = $reader.ReadInt32()
        if ($reader.ReadUInt32() -ne 0x4550) { throw 'Invalid PE signature.' }
        $machine = $reader.ReadUInt16()
        $bits = switch ($machine) { 0x014c {32}; 0x8664 {64}; default {0} }
    } finally { $reader.Dispose() }
    $v = $file.VersionInfo
    # Some legacy EA12 binaries expose only the human-readable FileVersion.
    if ($v.FileVersion -match '(\d+)\s*[.,]\s*(\d+)\s*[.,]\s*(\d+)\s*[.,]\s*(\d+)') {
        $version = '{0}.{1}.{2}.{3}' -f $matches[1],$matches[2],$matches[3],$matches[4]
        $major=[int]$matches[1]
    } else {
        $version = '{0}.{1}.{2}.{3}' -f $v.FileMajorPart,$v.FileMinorPart,$v.FileBuildPart,$v.FilePrivatePart
        $major=$v.FileMajorPart
    }
    [pscustomobject]@{path=$file.FullName;major=$major;bits=$bits;version=$version}
}

function Get-RegisteredExecutable([int]$Bits) {
    $base = $null; $key = $null
    try {
        $view = if ($Bits -eq 32) {[Microsoft.Win32.RegistryView]::Registry32} else {[Microsoft.Win32.RegistryView]::Registry64}
        $base = [Microsoft.Win32.RegistryKey]::OpenBaseKey([Microsoft.Win32.RegistryHive]::ClassesRoot, $view)
        $key = $base.OpenSubKey('EA.Repository\CLSID')
        if (!$key) { return $null }
        $clsid = [string]$key.GetValue(''); $key.Dispose(); $key = $null
        if (!$clsid) { return $null }
        $key = $base.OpenSubKey("CLSID\$clsid\LocalServer32")
        if (!$key) { return $null }
        $command = [Environment]::ExpandEnvironmentVariables([string]$key.GetValue(''))
        if ($command -match '^\s*"([^"]+\.exe)"') { return $matches[1] }
        if ($command -match '^\s*(.+?\.exe)(?:\s|$)') { return $matches[1] }
        return $null
    } catch { return $null }
    finally { if ($key) {$key.Dispose()}; if ($base) {$base.Dispose()} }
}

function Find-Installations {
    $paths = New-Object 'System.Collections.Generic.List[string]'
    foreach ($bits in 32,64) {
        $registered = Get-RegisteredExecutable $bits
        if ($registered) {$paths.Add($registered)}
    }
    foreach ($folder in @($env:ProgramFiles, ${env:ProgramFiles(x86)})) {
        if ($folder) {$paths.Add((Join-Path $folder 'Sparx Systems\EA\EA.exe'))}
    }
    # Discover shortcuts, including independently installed EA12/17 on non-system drives.
    $shortcutRoots = @(
        [Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('CommonDesktopDirectory'),
        [Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('CommonPrograms')
    ) | Where-Object {$_ -and (Test-Path -LiteralPath $_ -PathType Container)}
    $wsh = $null
    try {
        $wsh = New-Object -ComObject WScript.Shell
        foreach ($dir in $shortcutRoots) {
            # Desktop is scanned non-recursively; Start Menu program directories are recursive.
            $recurse = $dir -in @([Environment]::GetFolderPath('Programs'),[Environment]::GetFolderPath('CommonPrograms'))
            foreach ($link in @(Get-ChildItem -LiteralPath $dir -Filter '*.lnk' -File -Recurse:$recurse -ErrorAction SilentlyContinue | Where-Object {$_.BaseName -match '(?i)Enterprise Architect|^EA(?:[_. -]?\d+)?$'})) {
                try { $target = $wsh.CreateShortcut($link.FullName).TargetPath; if ($target) {$paths.Add($target)} } catch {}
            }
        }
    } catch { Write-Warning "Could not read shortcuts: $($_.Exception.Message)" }
    finally { if ($wsh) {[void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($wsh)} }
    foreach ($path in @($EA12Path,$EA17Path)) {if ($path) {$paths.Add($path)}}
    foreach ($path in @($paths | Sort-Object -Unique)) {
        if (Test-Path -LiteralPath $path -PathType Leaf) {
            try { Read-Executable $path } catch { Write-Warning "Could not inspect $path : $($_.Exception.Message)" }
        }
    }
}

function Choose-Client($case, $installations) {
    $override = if ($case.major -eq 12) {$EA12Path} else {$EA17Path}
    if ($override) {
        $selected = Read-Executable $override
        if ($selected.major -ne $case.major -or $selected.bits -ne $case.bits -or $selected.version -ne $case.expectedVersion) {
            throw "Explicit executable has unexpected version or architecture: $($selected.version), $($selected.bits)-bit."
        }
        return $selected
    }
    $matches = @($installations | Where-Object {$_.major -eq $case.major -and $_.bits -eq $case.bits -and $_.version -eq $case.expectedVersion})
    if ($matches.Count -eq 0) {throw "Expected $($case.client) $($case.expectedVersion), $($case.bits)-bit executable not found. Use -EA$($case.major)Path."}
    if ($matches.Count -gt 1) {
        $registered = Get-RegisteredExecutable $case.bits
        $registeredMatch = @($matches | Where-Object {$_.path -ieq $registered})
        if ($registeredMatch.Count -eq 1) {return $registeredMatch[0]}
        throw "Multiple matching executables found. Specify -EA$($case.major)Path."
    }
    return $matches[0]
}

function Write-Json($value,[string]$path) {
    $value | ConvertTo-Json -Depth 16 | Set-Content -LiteralPath $path -Encoding UTF8
}

function Escape-MarkdownCell([object]$value) {
    if ($null -eq $value) {return ''}
    return ([string]$value).Replace('|','\|').Replace("`r",' ').Replace("`n",' ')
}

function Get-WindowsPowerShell([int]$bits) {
    if ($bits -eq 32) {return (Join-Path $env:SystemRoot 'SysWOW64\WindowsPowerShell\v1.0\powershell.exe')}
    if ([Environment]::Is64BitProcess) {return (Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe')}
    return (Join-Path $env:SystemRoot 'Sysnative\WindowsPowerShell\v1.0\powershell.exe')
}

$installations = @()
try { $installations = @(Find-Installations) } catch {Write-Warning $_.Exception.Message}
$results = New-Object 'System.Collections.Generic.List[object]'
foreach ($case in $cases) {
    $format = $case.format
    $caseDir = Join-Path $runDir $format
    New-Item -ItemType Directory -Path $caseDir -Force | Out-Null
    $result = [ordered]@{format=$format;client=$case.client;expectedVersion=$case.expectedVersion;expectedBits=$case.bits;status='Blocked';stage='preflight';error=$null;executable=$null;inputSha256=$null;copySha256=$null;fixtureUnchanged=$null;workerExitCode=$null;lastCheckpoint=$null;details=$null}
    Write-Host "`n[$($case.client) / .$format]"
    try {
        if (![Environment]::Is64BitOperatingSystem) {throw 'A 64-bit Windows host is required for the two-client test.'}
        $selected = Choose-Client $case $installations
        $result.executable = $selected
        Write-Host "$($selected.version) / $($selected.bits)-bit: $($selected.path)"
        $fixture = Join-Path $fixtureDir "source.$format"
        $result.inputSha256 = (Get-FileHash -LiteralPath $fixture -Algorithm SHA256).Hash
        if ($result.inputSha256 -ne $case.sha256) {throw 'Fixture SHA-256 mismatch; refusing to edit an unexpected project.'}
        $ps = Get-WindowsPowerShell $case.bits
        if (!(Test-Path -LiteralPath $ps -PathType Leaf)) {throw "Required Windows PowerShell executable missing: $ps"}
        if (!(Test-Path -LiteralPath $worker -PathType Leaf)) {throw 'Acceptance worker is missing.'}
        if ($Preflight) {
            $result.status = 'Ready (preflight only)'; $result.stage = 'preflight complete'
        } else {
            if (@(Get-Process -Name EA -ErrorAction SilentlyContinue).Count -ne 0) {throw 'Existing EA process detected. Close all EA windows normally and rerun. No process was terminated.'}
            $project = Join-Path $caseDir "source.$format"
            Copy-Item -LiteralPath $fixture -Destination $project
            $result.copySha256 = (Get-FileHash -LiteralPath $project -Algorithm SHA256).Hash
            if ($result.copySha256 -ne $case.sha256) {throw 'Disposable copy SHA-256 mismatch.'}
            $result.stage = 'launch worker'
            $workerJson = Join-Path $caseDir 'worker-result.json'
            # 32-bit Windows PowerShell defaults to Restricted when its own policy is undefined.
            # RemoteSigned is process-scoped, permits this locally created script, preserves
            # origin/signature checks and is still subordinate to machine/user Group Policy.
            # No elevation, registry change, persistent policy change, or Bypass is used.
            $policy = if ($case.bits -eq 32) {' -ExecutionPolicy RemoteSigned'} else {''}
            $arguments = ('-NoLogo -NoProfile -NonInteractive{0} -File "{1}" -Project "{2}" -ExpectedExecutable "{3}" -ExpectedVersion "{4}" -ExpectedBits {5} -EvidenceDirectory "{6}" -ExpectedSha256 "{7}"' -f $policy,$worker,$project,$selected.path,$case.expectedVersion,$case.bits,$caseDir,$case.sha256)
            if ($SkipDiagramImages) {$arguments += ' -SkipDiagramImages'}
            # Start and own the process handle directly. Start-Process -PassThru can lose the
            # ExitCode on Windows PowerShell 5.1 when the child exits before it is queried.
            $info = New-Object System.Diagnostics.ProcessStartInfo
            $info.FileName=$ps; $info.Arguments=$arguments
            $info.UseShellExecute=$false; $info.CreateNoWindow=$true
            $info.RedirectStandardOutput=$true; $info.RedirectStandardError=$true
            $process = New-Object System.Diagnostics.Process
            $process.StartInfo=$info
            try {
                if (!$process.Start()) {throw 'Unable to start the isolated Windows PowerShell worker.'}
                $stdout=$process.StandardOutput.ReadToEndAsync()
                $stderr=$process.StandardError.ReadToEndAsync()
                $timedOut = !$process.WaitForExit($TimeoutSeconds * 1000)
                if ($timedOut) {
                    # Stop only the PowerShell worker we started, never any EA process.
                    if (!$process.HasExited) {$process.Kill()}
                }
                $process.WaitForExit()
                $stdout.GetAwaiter().GetResult() | Set-Content -LiteralPath (Join-Path $caseDir 'worker.stdout.log') -Encoding UTF8
                $stderr.GetAwaiter().GetResult() | Set-Content -LiteralPath (Join-Path $caseDir 'worker.stderr.log') -Encoding UTF8
                $result.workerExitCode = $process.ExitCode
                if ($timedOut) {
                    $result.status='Failed'; $result.stage='timeout'
                    $progressPath = Join-Path $caseDir 'progress.log'
                    if (Test-Path -LiteralPath $progressPath -PathType Leaf) {$result.lastCheckpoint = Get-Content -LiteralPath $progressPath -Encoding UTF8 -Tail 1}
                    throw "Worker exceeded $TimeoutSeconds seconds. Last checkpoint: $($result.lastCheckpoint). If an EA dialog remains, inspect it before closing normally."
                }
            } finally {$process.Dispose()}
            if (!(Test-Path -LiteralPath $workerJson -PathType Leaf)) {
                $result.status='Failed'; $result.stage='worker startup'
                throw 'Worker did not write its result. See worker.stderr.log and worker.stdout.log.'
            }
            $detail = Get-Content -LiteralPath $workerJson -Raw -Encoding UTF8 | ConvertFrom-Json
            $result.details = $detail
            $result.stage = $detail.stage; $result.error = $detail.error
            if ($result.workerExitCode -eq 0 -and $detail.verified -eq $true -and $detail.status -eq 'Verified') {$result.status='Verified'}
            else {$result.status='Failed'; if (!$result.error) {$result.error="Worker exit code $($result.workerExitCode)."}}
            # Allow the exact owned client to finish exiting before the next independent case.
            for ($i=0;$i -lt 20 -and @(Get-Process -Name EA -ErrorAction SilentlyContinue).Count -gt 0;$i++) {Start-Sleep -Milliseconds 500}
        }
    } catch {
        $result.error = $_.Exception.Message
        if ($result.stage -eq 'launch worker') {$result.status = 'Failed'}
    }
    if ($result.inputSha256 -eq $case.sha256) {
        try {$result.fixtureUnchanged=((Get-FileHash -LiteralPath $fixture -Algorithm SHA256).Hash -eq $case.sha256)}
        catch {$result.fixtureUnchanged=$false}
        if (!$result.fixtureUnchanged) {$result.status='Failed'; $result.stage='fixture integrity'; $result.error='Baseline fixture changed or became unreadable during the run.'}
    }
    $results.Add([pscustomobject]$result)
    Write-Json ([pscustomobject]$result) (Join-Path $caseDir 'case-result.json')
    Write-Host "$($result.status) - $($result.stage)"
    if ($result.error) {Write-Warning $result.error}
}

$finished = Get-Date
$expectedStatus = if ($Preflight) {'Ready (preflight only)'} else {'Verified'}
$passCount = @($results | Where-Object {$_.status -eq $expectedStatus}).Count
$total = $cases.Count
$summary = [ordered]@{schemaVersion=1;runId=$runId;started=$started.ToString('o');finished=$finished.ToString('o');preflightOnly=[bool]$Preflight;fixtureDirectory=$fixtureDir;passCount=$passCount;total=$total;allPassed=($passCount -eq $total);cases=@($results.ToArray())}
Write-Json ([pscustomobject]$summary) $jsonPath
$lines = New-Object 'System.Collections.Generic.List[string]'
$lines.Add('# EA Generator v0.7.0 - EA 12 / EA 17 client acceptance')
$lines.Add(''); $lines.Add("Run: $runId  "); $lines.Add("Started: $($summary.started)  "); $lines.Add("Finished: $($summary.finished)  ")
if ($Preflight) {$lines.Add('**Preflight only: no EA client was opened, edited or verified.**')}
else {$lines.Add("**Real-client acceptance: $passCount / $total selected cases verified.**")}
$lines.Add(''); $lines.Add('| Client | Format | Executable version / architecture | Result | Final stage |')
$lines.Add('| --- | --- | --- | --- | --- |')
foreach ($r in $results) {
    $version = if ($r.executable) {"$($r.executable.version) / $($r.executable.bits)-bit"} else {'Not resolved'}
    $lines.Add("| $($r.client) | .$($r.format) | $version | $($r.status) | $(Escape-MarkdownCell $r.stage) |")
}
$lines.Add('')
$lines.Add('## Evidence and limitations')
$lines.Add('')
$lines.Add('The fixtures are the existing v0.7.0 Python source-generated projects. Their SHA-256 values are pinned; every client receives a fresh disposable copy. Verification uses the public EA.Repository COM API, not manual visual inspection. No existing EA process is stopped and no source-project file is edited. Diagram images, when exported successfully, are evidence from the real client; they are not manually inspected by this script.')
foreach ($r in $results) {
    $lines.Add(''); $lines.Add("### $($r.client) / .$($r.format)")
    $lines.Add("- Result: **$($r.status)**")
    if ($r.executable) {$lines.Add("- Executable: $($r.executable.path)")}
    if ($r.inputSha256) {$lines.Add("- Original SHA-256: $($r.inputSha256)")}
    if ($null -ne $r.fixtureUnchanged) {$lines.Add("- Baseline SHA-256 unchanged: $($r.fixtureUnchanged)")}
    if ($r.copySha256) {$lines.Add("- Disposable copy initial SHA-256: $($r.copySha256)")}
    if ($r.error) {$lines.Add("- Error: $(Escape-MarkdownCell $r.error)")}
    if ($r.lastCheckpoint) {$lines.Add("- Last completed/entered checkpoint: $(Escape-MarkdownCell $r.lastCheckpoint)")}
    $lines.Add("- [Case result]($($r.format)/case-result.json)")
    if ($r.details) {
        $lines.Add("- EA LibraryVersion: $(Escape-MarkdownCell $r.details.libraryVersion)")
        if ($r.details.originalName) {$lines.Add("- Original class name: $(Escape-MarkdownCell $r.details.originalName)")}
        if ($r.details.persistedName) {$lines.Add("- Reopened class name: $(Escape-MarkdownCell $r.details.persistedName)")}
        if ($r.details.originalRectangle) {$lines.Add("- Original rectangle (left, top, right, bottom): $($r.details.originalRectangle -join ', ')")}
        if ($r.details.savedRectangle) {$lines.Add("- Reopened rectangle: $($r.details.savedRectangle -join ', ')")}
        if ($r.details.unchangedOccurrence) {$lines.Add("- Independently preserved occurrence rectangle: $($r.details.unchangedOccurrence -join ', ')")}
        if ($r.details.finalSha256) {$lines.Add("- Disposable copy final SHA-256: $($r.details.finalSha256)")}
        foreach ($check in @($r.details.checks)) {$lines.Add("- PASS: $(Escape-MarkdownCell $check)")}
        foreach ($warning in @($r.details.warnings)) {$lines.Add("- WARNING: $(Escape-MarkdownCell $warning)")}
        foreach ($img in @($r.details.images)) {$lines.Add("- [Diagram evidence: $img]($($r.format)/$img)")}
        $lines.Add("- [Worker result]($($r.format)/worker-result.json)")
    }
    if (Test-Path -LiteralPath (Join-Path $runDir "$($r.format)\worker.stderr.log")) {$lines.Add("- [Worker stderr]($($r.format)/worker.stderr.log)")}
    if (Test-Path -LiteralPath (Join-Path $runDir "$($r.format)\worker.stdout.log")) {$lines.Add("- [Worker stdout]($($r.format)/worker.stdout.log)")}
    if (Test-Path -LiteralPath (Join-Path $runDir "$($r.format)\progress.log")) {$lines.Add("- [Worker checkpoints]($($r.format)/progress.log)")}
}
$lines.Add(''); $lines.Add('## Scope')
$lines.Add('This run verifies only the specified v0.7.0 Python source fixtures and actual installed versions. It does not establish support for all source languages, all seven legacy UML diagram kinds, other client builds, or manual image quality.')
$lines | Set-Content -LiteralPath $reportPath -Encoding UTF8
if (!$Preflight) {
    $pointer = if ($SelectedFormat -eq 'all') {'latest-run.txt'} else {"latest-$SelectedFormat-run.txt"}
    $reportPath | Set-Content -LiteralPath (Join-Path $resultsDir $pointer) -Encoding UTF8
}
Write-Host "`nMarkdown report: $reportPath"
Write-Host "JSON report:     $jsonPath"
if ($passCount -ne $total) {exit 1}
exit 0
