$ErrorActionPreference = 'Stop'

$project = Join-Path $PSScriptRoot 'NRJournal.Windows.csproj'
$publishDirectory = Join-Path $PSScriptRoot 'publish\win-x64'
$script = Join-Path $PSScriptRoot 'installer\NR-eJournal.iss'
$compilerCommand = Get-Command 'ISCC.exe' -ErrorAction SilentlyContinue

if ($null -eq $compilerCommand) {
    $compilerCandidates = @(
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 6\ISCC.exe')
    )
    $compilerPath = $compilerCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
    if ($null -eq $compilerPath) {
        throw 'Inno Setup 6 is required to build the installer. Install it and add ISCC.exe to PATH, or use its default installation path.'
    }
} else {
    $compilerPath = $compilerCommand.Source
}

dotnet publish $project --configuration Release --runtime win-x64 --self-contained true `
    --output $publishDirectory `
    -p:PublishSingleFile=true `
    -p:IncludeNativeLibrariesForSelfExtract=true `
    -p:DebugType=None `
    -p:DebugSymbols=false
if ($LASTEXITCODE -ne 0) {
    throw "Self-contained Windows publish failed with exit code $LASTEXITCODE."
}

$installerOutputDirectory = Join-Path $PSScriptRoot 'publish\installer'
New-Item -ItemType Directory -Force -Path $installerOutputDirectory | Out-Null

& $compilerPath $script
if ($LASTEXITCODE -ne 0) {
    throw "Inno Setup compilation failed with exit code $LASTEXITCODE."
}
