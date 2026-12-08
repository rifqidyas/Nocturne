; Nocturne for Windows: the installer (Inno Setup 6).
; Built by `gradlew :desktop:packageInno`, which passes AppVersion, SourceDir (the app folder
; from createDistributable), OutputDir and IconFile.
;
; Why not the MSI installer jpackage makes: a per-user MSI keeps its rollback files in
; X:\Config.Msi at the root of the drive it installs to. On a second drive (D:\) Windows often
; doesn't let a normal user set the security of that folder, and the update stops with
; "Could not set file security ... Config.Msi ... Error: 5". This installer only writes into
; the app's own folder, so Nocturne can live on any drive and update without admin rights.

#ifndef AppVersion
  #error AppVersion is passed by the Gradle task packageInno
#endif

[Setup]
; Fixed: a newer installer updates the installed app instead of adding a second one.
AppId={{8C2B7E4A-3F1D-4B6E-9A57-1D0E6C4F2B93}
AppName=Nocturne
AppVersion={#AppVersion}
AppVerName=Nocturne {#AppVersion}
AppPublisher=Nocturne
AppComments=Pemutar musik tanpa iklan
VersionInfoVersion={#AppVersion}
VersionInfoDescription=Nocturne Setup
; For this Windows account only, so no administrator rights are asked:
; %LOCALAPPDATA%\Programs\Nocturne unless another folder (or drive) is chosen.
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=commandline
DefaultDirName={code:DefaultInstallDir}
UsePreviousAppDir=yes
DisableProgramGroupPage=yes
DisableWelcomePage=yes
DisableReadyPage=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir={#OutputDir}
OutputBaseFilename=Nocturne-{#AppVersion}
SetupIconFile={#IconFile}
UninstallDisplayIcon={app}\Nocturne.exe
UninstallDisplayName=Nocturne
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
; Nocturne is closed by the app before an update; this covers a setup started by hand.
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[InstallDelete]
; The previous version's program files (its jars have other names); your data is in %APPDATA%.
; Only in a folder Nocturne is already in: a chosen folder may hold someone's own "app" folder.
Type: filesandordirs; Name: "{app}\app"; Check: IsNocturneFolder
Type: filesandordirs; Name: "{app}\runtime"; Check: IsNocturneFolder

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Nocturne"; Filename: "{app}\Nocturne.exe"
Name: "{autodesktop}\Nocturne"; Filename: "{app}\Nocturne.exe"; Tasks: desktopicon

[Run]
; Also after an update from inside the app (silent), so Nocturne comes back by itself.
Filename: "{app}\Nocturne.exe"; Description: "{cm:LaunchProgram,Nocturne}"; Flags: nowait postinstall

[Code]
const
  // upgradeUuid of the MSI installer Nocturne 1.5.x and older came with.
  OldMsiUpgradeCode = '{5B7F3C2E-8A41-4D6B-9F0E-2C1A7D93E4B8}';

function MsiEnumRelatedProducts(UpgradeCode: String; Reserved: DWORD; Index: DWORD; ProductBuf: String): UINT;
  external 'MsiEnumRelatedProductsW@msi.dll stdcall';
function MsiGetProductInfo(Product: String; Prop: String; ValueBuf: String; var Len: DWORD): UINT;
  external 'MsiGetProductInfoW@msi.dll stdcall';

var
  OldSearched: Boolean;
  OldProduct: String;  // product code of the Nocturne installed by the old MSI installer
  OldDir: String;      // and its folder

// The Nocturne installed by the old MSI installer, if any.
procedure FindOldMsi();
var
  Buf: String;
  Len: DWORD;
begin
  if OldSearched then Exit;
  OldSearched := True;
  SetLength(Buf, 39);
  if MsiEnumRelatedProducts(OldMsiUpgradeCode, 0, 0, Buf) <> 0 then Exit;
  OldProduct := Copy(Buf, 1, 38);
  Len := 1024;
  SetLength(Buf, Len);
  if MsiGetProductInfo(OldProduct, 'InstallLocation', Buf, Len) = 0 then
    OldDir := RemoveBackslashUnlessRoot(Copy(Buf, 1, Len));
  Log('Old Nocturne (MSI) found: ' + OldProduct + ' in "' + OldDir + '"');
end;

// The chosen folder already has Nocturne in it (an update, or the old MSI version's folder).
function IsNocturneFolder(): Boolean;
begin
  Result := FileExists(ExpandConstant('{app}\Nocturne.exe'));
end;

// A first install goes where the old MSI version was (same shortcuts, same drive).
function DefaultInstallDir(Param: String): String;
begin
  FindOldMsi();
  if OldDir <> '' then Result := OldDir
  else Result := ExpandConstant('{autopf}\Nocturne');
end;

function MsiUninstall(Verb: String): Boolean;
var
  Code: Integer;
  Params: String;
begin
  Params := '/x ' + OldProduct + ' /qn /norestart';
  if Verb = '' then
    Result := Exec(ExpandConstant('{sys}\msiexec.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, Code)
  else
    Result := ShellExec(Verb, ExpandConstant('{sys}\msiexec.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, Code);
  // 1605: already gone; 3010: done, a restart finishes it.
  Result := Result and ((Code = 0) or (Code = 1605) or (Code = 3010));
  Log(Format('msiexec %s (%s): %d', [Params, Verb, Code]));
end;

// Removes the old MSI version first, so Windows lists Nocturne once and its uninstaller
// can't later delete the files of this one.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Result := '';
  FindOldMsi();
  if OldProduct = '' then Exit;
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/IM Nocturne.exe /F', '', SW_HIDE, ewWaitUntilTerminated, Code);
  // On D:\ and other drives the old installer can need administrator rights (D:\Config.Msi):
  // then Windows asks once.
  if not MsiUninstall('') and not MsiUninstall('runas') then
    SuppressibleMsgBox('The previous Nocturne could not be removed. Nocturne will still be installed; ' +
      'you can remove the old entry later in Settings > Apps.', mbInformation, MB_OK, IDOK);
end;
