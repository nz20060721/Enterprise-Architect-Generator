param(
    [Parameter(Mandatory)][string]$Project,
    [Parameter(Mandatory)][string]$ElementGuid,
    [Parameter(Mandatory)][string]$ExpectedExecutable,
    [Parameter(Mandatory)][string]$EvidenceDirectory
)
# Local acceptance only. Use an independently generated disposable project, not an existing user's model.
$ErrorActionPreference = 'Stop'
$Project = (Resolve-Path -LiteralPath $Project).Path
$ExpectedExecutable = (Resolve-Path -LiteralPath $ExpectedExecutable).Path
$EvidenceDirectory = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$before = @(Get-Process EA -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
$repository = $null; $owned = $null; $opened = $false
function Assert-That($condition, $message) { if (!$condition) { throw $message } }
function AllDiagrams($packages) {
    for ($i = 0; $i -lt $packages.Count; $i++) {
        $package = $packages.GetAt($i)
        for ($j = 0; $j -lt $package.Diagrams.Count; $j++) { $package.Diagrams.GetAt($j) }
        AllDiagrams $package.Packages
    }
}
function FindOccurrences($repository, $elementId) {
    foreach ($diagram in @(AllDiagrams $repository.Models)) {
        for ($i = 0; $i -lt $diagram.DiagramObjects.Count; $i++) {
            $placement = $diagram.DiagramObjects.GetAt($i)
            if ($placement.ElementID -eq $elementId) { [pscustomobject]@{Diagram=$diagram; Placement=$placement} }
        }
    }
}
try {
    $repository = New-Object -ComObject EA.Repository
    Start-Sleep -Milliseconds 1400
    $processes = @(Get-Process EA | Where-Object { $_.Id -notin $before -and $_.Path -eq $ExpectedExecutable })
    Assert-That ($processes.Count -eq 1) 'No isolated EA process for the specified build; refusing to edit.'
    $owned = $processes[0]
    Assert-That ($repository.OpenFile($Project)) 'EA OpenFile failed.'
    $opened = $true
    $element = $repository.GetElementByGuid($ElementGuid)
    Assert-That ($null -ne $element -and $element.ElementGUID -eq $ElementGuid) 'Source element GUID not found.'
    $originalName = $element.Name
    $occurrences = @(FindOccurrences $repository $element.ElementID)
    Assert-That ($occurrences.Count -ge 1 -and $element.Methods.Count -ge 1) 'Source diagram or operation missing.'
    Assert-That ($element.Connectors.Count -ge 1) 'Source relationship missing.'
    $diagram = $occurrences[0].Diagram; $p = $occurrences[0].Placement
    [void]$repository.OpenDiagram($diagram.DiagramID)
    Assert-That ($repository.GetCurrentDiagram().DiagramID -eq $diagram.DiagramID) 'Native diagram did not open.'
    $suffix = [IO.Path]::GetExtension($Project).TrimStart('.')
    try { [void]$repository.GetProjectInterface().PutDiagramImageToFile($diagram.DiagramGUID, (Join-Path $EvidenceDirectory "source-$suffix.png"), 1) }
    catch { Write-Warning "Diagram export failed: $($_.Exception.Message)" }
    # Unicode edit independent of script file encoding (Windows PowerShell 5.1).
    $newName = $originalName + [char]0x7F16 + [char]0x8F91
    $element.Name = $newName
    Assert-That ($element.Update()) 'EA element update failed.'
    $p.Left += 35; $p.Right += 35; $p.Top -= 20; $p.Bottom -= 20
    $expectedLeft = [int]$p.Left
    Assert-That ($p.Update()) 'EA diagram rectangle update failed.'
    $diagramId = $diagram.DiagramID
    [void]$repository.ReloadDiagram($diagramId); [void]$repository.SaveDiagram($diagramId)
    $repository.CloseFile(); $opened = $false
    Assert-That ($repository.OpenFile($Project)) 'EA reopen failed.'
    $opened = $true
    $reopened = $repository.GetElementByGuid($ElementGuid)
    Assert-That ($reopened.Name -ceq $newName) 'Unicode rename not persisted.'
    $saved = @(FindOccurrences $repository $reopened.ElementID | Where-Object {$_.Diagram.DiagramID -eq $diagramId})
    Assert-That ($saved.Count -eq 1 -and [int]$saved[0].Placement.Left -eq $expectedLeft) 'Rectangle did not persist.'
    [void]$repository.OpenDiagram($diagramId)
    $result = [pscustomobject]@{format=$suffix; executableVersion=(Get-Item $ExpectedExecutable).VersionInfo.ProductVersion;
        libraryVersion=$repository.LibraryVersion; originalName=$originalName; persistedName=$reopened.Name;
        diagramCount=@(AllDiagrams $repository.Models).Count; placements=$occurrences.Count; methods=$reopened.Methods.Count;
        connectors=$reopened.Connectors.Count; savedRectangleLeft=$expectedLeft; verified=$true}
    $result | ConvertTo-Json -Depth 5 | Set-Content -Encoding UTF8 (Join-Path $EvidenceDirectory "client-$suffix.json")
    $result | ConvertTo-Json -Depth 5
} finally {
    if ($null -ne $repository -and $null -ne $owned) {
        if ($opened) { $repository.CloseFile() }
        $repository.Exit()
    }
    if ($null -ne $repository) { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($repository) }
}
