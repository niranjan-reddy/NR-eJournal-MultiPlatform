#define AppName "NR eJournal"
#define AppVersion "5.1.5"
#define AppPublisher "NR eJournal"
#define AppId "NR-eJournal-Desktop"

[Setup]
AppId={#AppId}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
DefaultDirName={autopf}\NR eJournal
DefaultGroupName=NR eJournal
DisableProgramGroupPage=yes
UsePreviousAppDir=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
LicenseFile=..\..\EULA.txt
OutputDir=..\publish\installer
OutputBaseFilename=NR-eJournal-Setup-{#AppVersion}-x64
UninstallDisplayIcon={app}\NRJournal.Windows.exe
WizardStyle=modern
Compression=lzma2
SolidCompression=yes
CloseApplications=yes
RestartApplications=no
Uninstallable=yes

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"; Flags: unchecked

[Files]
Source: "..\publish\win-x64\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\NR eJournal"; Filename: "{app}\NRJournal.Windows.exe"; WorkingDir: "{app}"
Name: "{autodesktop}\NR eJournal"; Filename: "{app}\NRJournal.Windows.exe"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\NRJournal.Windows.exe"; Description: "Launch NR eJournal"; Flags: postinstall nowait skipifsilent

[Code]
function NextVersionPart(var Version: String): Integer;
var
  DotPosition: Integer;
  Part: String;
begin
  DotPosition := Pos('.', Version);
  if DotPosition = 0 then
  begin
    Part := Version;
    Version := '';
  end
  else
  begin
    Part := Copy(Version, 1, DotPosition - 1);
    Delete(Version, 1, DotPosition);
  end;
  Result := StrToIntDef(Part, 0);
end;

function CompareVersions(LeftVersion, RightVersion: String): Integer;
var
  Index, LeftPart, RightPart: Integer;
begin
  Result := 0;
  for Index := 1 to 3 do
  begin
    LeftPart := NextVersionPart(LeftVersion);
    RightPart := NextVersionPart(RightVersion);
    if LeftPart < RightPart then
    begin
      Result := -1;
      Exit;
    end;
    if LeftPart > RightPart then
    begin
      Result := 1;
      Exit;
    end;
  end;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  InstalledVersion, UninstallCommand: String;
  ResultCode: Integer;
  UninstallKey: String;
begin
  Result := '';
  UninstallKey := 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{#AppId}_is1';
  if not RegQueryStringValue(HKA, UninstallKey, 'DisplayVersion', InstalledVersion) then
    Exit;

  if CompareVersions(InstalledVersion, '{#AppVersion}') > 0 then
  begin
    Result := 'A newer version (' + InstalledVersion + ') is already installed. Setup cannot downgrade it.';
    Exit;
  end;

  if CompareVersions(InstalledVersion, '{#AppVersion}') = 0 then
    Exit;

  if not RegQueryStringValue(HKA, UninstallKey, 'UninstallString', UninstallCommand) then
  begin
    Result := 'The existing version could not be located for removal. Close Setup and uninstall it from Windows Settings.';
    Exit;
  end;

  if not Exec(UninstallCommand, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '',
    SW_HIDE, ewWaitUntilTerminated, ResultCode) or (ResultCode <> 0) then
  begin
    Result := 'The existing version could not be uninstalled. Close NR eJournal and try Setup again.';
    Exit;
  end;
end;
