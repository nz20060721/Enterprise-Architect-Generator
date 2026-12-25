[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Project,
    [Parameter(Mandatory)][string]$ExpectedExecutable,
    [Parameter(Mandatory)][string]$ExpectedVersion,
    [Parameter(Mandatory)][ValidateSet(32,64)][int]$ExpectedBits,
    [Parameter(Mandatory)][string]$EvidenceDirectory,
    [Parameter(Mandatory)][string]$ExpectedSha256,
    [switch]$SkipDiagramImages
)

# Internal worker. Invoked in the correct Windows PowerShell architecture by the launcher.
# The expected graph comes from the local v0.7.0 source-generated acceptance fixture.
$ErrorActionPreference = 'Stop'
$checks = New-Object 'System.Collections.Generic.List[string]'
$warnings = New-Object 'System.Collections.Generic.List[string]'
$images = New-Object 'System.Collections.Generic.List[string]'
$stage = 'worker preflight'; $repository = $null; $owned = $null; $opened = $false
$exitCode = 1
$workerBits = if ([Environment]::Is64BitProcess) {64} else {32}
$result = [ordered]@{status='Failed';verified=$false;stage=$stage;error=$null;libraryVersion=$null;actualExecutable=$null;workerBits=$workerBits;checks=@();warnings=@();images=@();originalName=$null;persistedName=$null;originalRectangle=$null;savedRectangle=$null;unchangedOccurrence=$null;diagramCount=$null;diagrams=@();elementCount=$null;relationshipCount=$null;finalSha256=$null}
$chineseName = [string][char]0x56FE + [char]0x4E66 + [char]0x9986
$newName = $chineseName + [char]0x7F16 + [char]0x8F91
$domainGuid = '{A723E678-B655-3154-8BCF-C253935180E1}'
$serviceGuid = '{A8182B9F-7482-3CBC-A47C-851D1ACF6366}'
$repositoryGuid = '{7BD7FB98-2D35-30FF-9FD1-2DF5860F097A}'
$libraryGuid = '{096BB785-3693-3201-865F-2054B3A03F91}'
$generalizationGuid = '{4FAE8C8B-EBDB-34B3-AADA-6213C94E1F8A}'
$dependencyGuid = '{2A5DABC9-76BE-3D6F-88BD-D4B37E8CF6EF}'
$expectedDiagrams = @(
    [pscustomobject]@{guid='{2D75859C-4D18-3F5B-9009-9957C4F26E01}';name='Classes 1';elements=@($repositoryGuid,$libraryGuid);connector=$generalizationGuid;file='01-domain-class'},
    [pscustomobject]@{guid='{D9772C1C-0924-32B1-932F-85284370209A}';name='Classes 1';elements=@($libraryGuid,$repositoryGuid);connector=$generalizationGuid;file='02-service-class'},
    [pscustomobject]@{guid='{AA95B071-2813-3FE3-BE50-562FB5453CC1}';name='Modules 1';elements=@($domainGuid,$serviceGuid);connector=$dependencyGuid;file='03-module-component'}
)

function Assert-That($condition,[string]$message) {if (!$condition) {throw $message}}
function Trace-Checkpoint([string]$message) {
    # Persist immediately, so the parent retains the last attempted COM call even on timeout.
    $line='[{0}] {1}' -f (Get-Date).ToString('o'),$message
    Add-Content -LiteralPath (Join-Path $EvidenceDirectory 'progress.log') -Value $line -Encoding UTF8
}
function Set-Stage([string]$name) {$script:stage=$name; Trace-Checkpoint "ENTER $name"}
function Get-Sha256([string]$path) {
    # The 32-bit Windows PowerShell installation may not expose Get-FileHash.
    $stream=[IO.File]::OpenRead($path)
    $algorithm=[System.Security.Cryptography.SHA256]::Create()
    try {return ([BitConverter]::ToString($algorithm.ComputeHash($stream))).Replace('-','')}
    finally {$algorithm.Dispose(); $stream.Dispose()}
}
function All-Diagrams($packages) {
    for ($i=0;$i -lt $packages.Count;$i++) {
        $package = $packages.GetAt($i)
        for ($j=0;$j -lt $package.Diagrams.Count;$j++) {$package.Diagrams.GetAt($j)}
        All-Diagrams $package.Packages
    }
}
function Named-Element([string]$guid,[string]$name,[string]$type) {
    $el = $repository.GetElementByGuid($guid)
    Assert-That ($null -ne $el -and $el.ElementGUID -ieq $guid) "Missing element $guid."
    Assert-That ($el.Name -ceq $name) "Unexpected name for $guid. Expected '$name'; actual '$($el.Name)'."
    Assert-That ($el.Type -ieq $type) "Unexpected element type for ${guid}: $($el.Type)."
    return $el
}
function Find-Method($element,[string]$name,[string]$parameterName,[string]$parameterType) {
    $found = @()
    for ($i=0;$i -lt $element.Methods.Count;$i++) {
        $method=$element.Methods.GetAt($i); if ($method.Name -ceq $name) {$found += $method}
    }
    Assert-That ($found.Count -eq 1) "Expected exactly one method $($element.Name).$name."
    $method=$found[0]
    Assert-That ($method.Parameters.Count -eq 1) "Expected one parameter for $($element.Name).$name."
    $parameter=$method.Parameters.GetAt(0)
    Assert-That ($parameter.Name -ceq $parameterName -and $parameter.Type -ceq $parameterType) "Unexpected parameter for $($element.Name).$name."
}
function Find-Connector($source,[string]$guid,[string]$type,$destination) {
    $found=@()
    for ($i=0;$i -lt $source.Connectors.Count;$i++) {
        $c=$source.Connectors.GetAt($i); if ($c.ConnectorGUID -ieq $guid) {$found += $c}
    }
    Assert-That ($found.Count -eq 1) "Missing or duplicate connector $guid."
    $c=$found[0]
    Assert-That ($c.Type -ieq $type -and $c.ClientID -eq $source.ElementID -and $c.SupplierID -eq $destination.ElementID) "Incorrect connector type or endpoints for $guid."
    return $c
}
function Assert-Graph([string]$expectedLibraryName) {
    Trace-Checkpoint 'Read four elements by GUID'
    $domain = Named-Element $domainGuid 'domain' 'Component'
    $service = Named-Element $serviceGuid 'service' 'Component'
    $base = Named-Element $repositoryGuid 'Repository' 'Class'
    $library = Named-Element $libraryGuid $expectedLibraryName 'Class'
    Trace-Checkpoint 'Read EA class attributes, operations and parameters'
    Assert-That ($base.Methods.Count -eq 1 -and $library.Methods.Count -eq 2) 'Class operation count mismatch.'
    Assert-That ($library.Attributes.Count -eq 1) 'Class attribute count mismatch.'
    $attribute=$library.Attributes.GetAt(0)
    Assert-That ($attribute.Name -ceq 'title' -and $attribute.Type -ceq 'str') 'Class title attribute mismatch.'
    Find-Method $base 'find' 'identifier' 'int'
    Find-Method $library '__init__' 'title' 'str'
    Find-Method $library 'find' 'identifier' 'int'
    Trace-Checkpoint 'Read inheritance and component dependency connectors'
    $generalization=Find-Connector $library $generalizationGuid 'Generalization' $base
    $dependency=Find-Connector $service $dependencyGuid 'Dependency' $domain
    Trace-Checkpoint 'Enumerate model packages and diagrams'
    $all=@(All-Diagrams $repository.Models)
    Assert-That ($all.Count -eq 3) "Expected 3 generated diagrams; found $($all.Count)."
    $diagrams=@()
    foreach ($expected in $expectedDiagrams) {
        Trace-Checkpoint "Read diagram placements and links $($expected.guid)"
        $actual=@($all | Where-Object {$_.DiagramGUID -ieq $expected.guid})
        Assert-That ($actual.Count -eq 1) "Missing or duplicate diagram $($expected.guid)."
        $d=$actual[0]
        Assert-That ($d.Name -ceq $expected.name) "Unexpected diagram name for $($expected.guid)."
        $ids=@()
        for ($i=0;$i -lt $d.DiagramObjects.Count;$i++) {
            $element = $repository.GetElementByID($d.DiagramObjects.GetAt($i).ElementID)
            $ids += $element.ElementGUID
        }
        Assert-That ($ids.Count -eq 2 -and (($ids | Sort-Object) -join ',') -eq (($expected.elements | Sort-Object) -join ',')) "Placement membership mismatch in $($expected.guid)."
        $connectorIds=@()
        for ($i=0;$i -lt $d.DiagramLinks.Count;$i++) {$connectorIds += $d.DiagramLinks.GetAt($i).ConnectorID}
        $expectedId = if ($expected.connector -eq $generalizationGuid) {$generalization.ConnectorID} else {$dependency.ConnectorID}
        Assert-That ($connectorIds.Count -eq 1 -and $connectorIds[0] -eq $expectedId) "Diagram connector membership mismatch in $($expected.guid)."
        $diagrams += [pscustomobject]@{diagram=$d;expected=$expected}
    }
    return [pscustomobject]@{library=$library;diagrams=$diagrams}
}
function Open-NativeDiagram($diagram) {
    Trace-Checkpoint "OpenDiagram $($diagram.DiagramID)"
    [void]$repository.OpenDiagram($diagram.DiagramID)
    Trace-Checkpoint "GetCurrentDiagram $($diagram.DiagramID)"
    $current=$repository.GetCurrentDiagram()
    Assert-That ($null -ne $current -and $current.DiagramID -eq $diagram.DiagramID) "Native diagram did not activate: $($diagram.DiagramGUID)."
    Trace-Checkpoint "Activated $($diagram.DiagramID)"
}
function Export-NativeDiagram($diagram,[string]$filename) {
    if ($SkipDiagramImages) {return}
    try {
        $imagePath=Join-Path $EvidenceDirectory $filename
        Trace-Checkpoint "PutDiagramImageToFile $filename"
        [void]$repository.GetProjectInterface().PutDiagramImageToFile($diagram.DiagramGUID,$imagePath,1)
        Trace-Checkpoint "Returned from image export $filename"
        Assert-That (Test-Path -LiteralPath $imagePath -PathType Leaf) 'Diagram export did not create a file.'
        $stream=[IO.File]::OpenRead($imagePath)
        try {
            $signature=New-Object byte[] 8
            $read=$stream.Read($signature,0,8)
            Assert-That ($read -eq 8 -and [BitConverter]::ToString($signature) -eq '89-50-4E-47-0D-0A-1A-0A') 'Exported file is not a PNG.'
        } finally {$stream.Dispose()}
        $images.Add($filename)
    } catch {$warnings.Add("Optional image export $filename failed: $($_.Exception.Message)")}
}
function Get-Placement($diagram,[int]$elementId) {
    $found=@()
    for ($i=0;$i -lt $diagram.DiagramObjects.Count;$i++) {
        $p=$diagram.DiagramObjects.GetAt($i); if ($p.ElementID -eq $elementId) {$found += $p}
    }
    Assert-That ($found.Count -eq 1) 'Expected one placement for the edited element in this diagram.'
    return $found[0]
}
function Rectangle($p) {return @([int]$p.Left,[int]$p.Top,[int]$p.Right,[int]$p.Bottom)}

try {
    $EvidenceDirectory=(Resolve-Path -LiteralPath $EvidenceDirectory).Path
    $Project=(Resolve-Path -LiteralPath $Project).Path
    $ExpectedExecutable=(Resolve-Path -LiteralPath $ExpectedExecutable).Path
    $resultsRoot=(Resolve-Path -LiteralPath (Join-Path (Split-Path -Parent $PSScriptRoot) 'build\client-acceptance-results')).Path
    Assert-That ($EvidenceDirectory.StartsWith($resultsRoot + '\',[StringComparison]::OrdinalIgnoreCase)) 'Evidence directory is outside the acceptance run root.'
    Assert-That ((Split-Path -Parent $Project) -ieq $EvidenceDirectory) 'Project is not a disposable file inside the evidence directory.'
    Assert-That ([IO.Path]::GetFileName($Project) -match '^source\.(eap|qea|qeax)$') 'Unexpected disposable project filename.'
    Trace-Checkpoint 'Validated disposable path; checking hash, architecture and executable'
    Assert-That ((Get-Sha256 $Project) -eq $ExpectedSha256) 'Disposable project SHA-256 mismatch.'
    Assert-That ($result.workerBits -eq $ExpectedBits) 'Incorrect Windows PowerShell architecture.'
    $version=(Get-Item -LiteralPath $ExpectedExecutable).VersionInfo
    if ($version.FileVersion -match '(\d+)\s*[.,]\s*(\d+)\s*[.,]\s*(\d+)\s*[.,]\s*(\d+)') {
        $actualVersion='{0}.{1}.{2}.{3}' -f $matches[1],$matches[2],$matches[3],$matches[4]
    } else {$actualVersion='{0}.{1}.{2}.{3}' -f $version.FileMajorPart,$version.FileMinorPart,$version.FileBuildPart,$version.FilePrivatePart}
    Assert-That ($actualVersion -eq $ExpectedVersion) "Unexpected EA executable version: $actualVersion."
    Assert-That (@(Get-Process -Name EA -ErrorAction SilentlyContinue).Count -eq 0) 'Existing EA process detected; refusing to attach.'
    $checks.Add('Pinned disposable fixture, expected EA executable version and worker architecture verified.')

    Set-Stage 'COM activation'
    $repository=New-Object -ComObject EA.Repository
    Trace-Checkpoint 'EA.Repository activation returned'
    for ($i=0;$i -lt 30;$i++) {
        $running=@(Get-Process -Name EA -ErrorAction SilentlyContinue)
        if ($running.Count -ne 0) {break}
        Start-Sleep -Milliseconds 500
    }
    Assert-That ($running.Count -eq 1 -and $running[0].Path -ieq $ExpectedExecutable) 'No uniquely isolated EA process matching the expected executable; refusing to open or edit anything.'
    $owned=$running[0]; $result.actualExecutable=$owned.Path; $result.libraryVersion=$repository.LibraryVersion
    $checks.Add("Isolated actual EA process confirmed (PID $($owned.Id)).")

    Set-Stage 'open project'
    Trace-Checkpoint 'OpenFile first call'
    Assert-That ($repository.OpenFile($Project)) 'EA OpenFile returned false.'
    Trace-Checkpoint 'OpenFile first call returned true'
    $opened=$true
    $checks.Add('Opened the disposable project in the real client.')
    Set-Stage 'validate source graph'
    $graph=Assert-Graph $chineseName
    $result.originalName=$graph.library.Name; $result.elementCount=4; $result.relationshipCount=2; $result.diagramCount=$graph.diagrams.Count
    $checks.Add('Found the four expected GUIDs, exact Chinese class name, class attribute, three operations and their parameters, inheritance and component dependency endpoints.')
    $checks.Add('All three diagrams contain their expected two placements and native connector link.')
    if ($SkipDiagramImages) {$warnings.Add('Optional native PNG export explicitly skipped; diagram activation and model persistence are still required.')}
    Set-Stage 'activate and export original diagrams'
    $diagramFacts=@()
    foreach ($entry in $graph.diagrams) {
        Open-NativeDiagram $entry.diagram
        $diagramFacts += [pscustomobject]@{guid=$entry.diagram.DiagramGUID;name=$entry.diagram.Name;type=$entry.diagram.Type;placements=$entry.diagram.DiagramObjects.Count;links=$entry.diagram.DiagramLinks.Count}
        Export-NativeDiagram $entry.diagram ($entry.expected.file + '-before.png')
    }
    $result.diagrams=$diagramFacts
    $checks.Add('Activated both class views and the component view in the real client.')

    Set-Stage 'edit and save'
    $first=$graph.diagrams[0].diagram; $second=$graph.diagrams[1].diagram
    Open-NativeDiagram $first
    $placement=Get-Placement $first $graph.library.ElementID
    $other=Get-Placement $second $graph.library.ElementID
    $before=Rectangle $placement; $otherBefore=Rectangle $other
    $result.originalRectangle=$before
    Trace-Checkpoint 'Element.Update'
    $graph.library.Name=$newName
    Assert-That ($graph.library.Update()) 'EA element Update failed.'
    $placement.Left=[int]$placement.Left+35; $placement.Right=[int]$placement.Right+35
    $placement.Top=[int]$placement.Top-20; $placement.Bottom=[int]$placement.Bottom-20
    $expectedRectangle=Rectangle $placement
    Trace-Checkpoint 'DiagramObject.Update'
    Assert-That ($placement.Update()) 'EA diagram placement Update failed.'
    Trace-Checkpoint 'ReloadDiagram'
    [void]$repository.ReloadDiagram($first.DiagramID)
    Trace-Checkpoint 'SaveDiagram'
    [void]$repository.SaveDiagram($first.DiagramID)
    $checks.Add('Renamed the shared Chinese class and moved only its first class-diagram occurrence using EA COM; saved the diagram.')

    Set-Stage 'close and reopen'
    Trace-Checkpoint 'CloseFile before reopen'
    $repository.CloseFile(); $opened=$false
    Trace-Checkpoint 'OpenFile second call'
    Assert-That ($repository.OpenFile($Project)) 'EA failed to reopen its saved disposable project.'
    Trace-Checkpoint 'OpenFile second call returned true'
    $opened=$true
    $reopened=Assert-Graph $newName
    $saved=Get-Placement $reopened.diagrams[0].diagram $reopened.library.ElementID
    $otherSaved=Get-Placement $reopened.diagrams[1].diagram $reopened.library.ElementID
    $savedRectangle=Rectangle $saved; $otherAfter=Rectangle $otherSaved
    Assert-That (($savedRectangle -join ',') -eq ($expectedRectangle -join ',')) 'Edited rectangle did not persist after reopen.'
    Assert-That (($otherAfter -join ',') -eq ($otherBefore -join ',')) 'Editing one occurrence unexpectedly changed the other occurrence.'
    $result.persistedName=$reopened.library.Name; $result.savedRectangle=$savedRectangle; $result.unchangedOccurrence=$otherAfter
    $checks.Add('Reopened and rechecked unchanged GUIDs, exact Unicode rename, member data, relationship endpoints, all diagrams, all four saved rectangle coordinates and unchanged second occurrence.')
    foreach ($entry in $reopened.diagrams) { Open-NativeDiagram $entry.diagram }
    Open-NativeDiagram $reopened.diagrams[0].diagram
    Export-NativeDiagram $reopened.diagrams[0].diagram '01-domain-class-after.png'
    $checks.Add('All three diagrams activated again after reopening the saved project.')
    Trace-Checkpoint 'CloseFile after verification'
    $repository.CloseFile(); $opened=$false
    Set-Stage 'complete'; $result.status='Verified'; $result.verified=$true; $exitCode=0
} catch {
    $result.error=$_.Exception.Message
    if ($_.Exception.HResult) {$result.error += (' (HRESULT 0x{0:X8})' -f $_.Exception.HResult)}
} finally {
    if ($repository -and $owned) {
        if ($opened) {try {$repository.CloseFile()} catch {$warnings.Add("Closing disposable project failed: $($_.Exception.Message)")}}
        try {Trace-Checkpoint 'EA.Repository.Exit'; $repository.Exit(); Trace-Checkpoint 'EA.Repository.Exit returned'} catch {$warnings.Add("Owned EA client Exit failed: $($_.Exception.Message)")}
    }
    if ($repository) {try {[void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($repository)} catch {$warnings.Add("COM release failed: $($_.Exception.Message)")}}
    try {$result.finalSha256=Get-Sha256 $Project} catch {$warnings.Add('Could not hash the final disposable project.')}
    $result.stage=$stage; $result.checks=$checks.ToArray(); $result.warnings=$warnings.ToArray(); $result.images=$images.ToArray()
    [pscustomobject]$result | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'worker-result.json') -Encoding UTF8
    if ($result.error) {Write-Host $result.error}
    Write-Host "$($result.status) - $stage"
}
exit $exitCode
