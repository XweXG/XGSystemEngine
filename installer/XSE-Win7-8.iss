#define MyAppName "XG SYSTEM ENGINE (Win7/8)"
#define MyAppVersion "3.1.0"
#define MyAppPublisher "XG"
#define MyAppExeName "XGSystemEngine.exe"

[Setup]
AppId=XGSystemEngine1Win78
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\Programs\XGSystemEngine-Win7
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\dist\installer
OutputBaseFilename=XSE-Setup-3.1.0-Win7-8
SetupIconFile=..\host\windows\XseShell\XSE.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=6.1sp1
CloseApplications=yes
RestartApplications=no
VersionInfoVersion=3.1.0.0
VersionInfoCompany=XG
VersionInfoDescription=XG SYSTEM ENGINE Win7/8 安装程序
VersionInfoProductName=XG SYSTEM ENGINE

[Languages]
Name: "chs"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加图标:"; Flags: unchecked

[Files]
Source: "..\dist\win7-8-3.1.0\*"; DestDir: "{app}"; Excludes: "*.pdb,*.log,profile.txt,daemon-status.txt"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "安装说明.txt"; DestDir: "{app}"; Flags: ignoreversion isreadme

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "启动 XG SYSTEM ENGINE"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}"

[Code]
function InitializeSetup(): Boolean;
var
  Release: Cardinal;
  Found: Boolean;
begin
  Result := True;
  Found := RegQueryDWordValue(HKLM, 'SOFTWARE\Microsoft\NET Framework Setup\NDP\v4\Full', 'Release', Release);
  if (not Found) or (Release < 528040) then
  begin
    if MsgBox('检测到 .NET Framework 4.8 未安装或版本不足。' + #13#10 +
              'Win7/8 版需要 .NET Framework 4.8 和 Universal CRT (KB2999226)。' + #13#10 +
              '仍要继续安装吗？（安装后程序可能无法启动）',
              mbConfirmation, MB_YESNO) = IDNO then
      Result := False;
  end;
end;


