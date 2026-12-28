# Registers a per-user Start Menu shortcut for the default data folder. Run again if the portable folder moves.
#
# -Remove deletes what Deadliner for Windows registered for the current Windows user: its Start Menu shortcuts, the
# notification identities com.deadliner.windows and com.deadliner.windows.preview.* (one per separate data folder),
# their COM activators and their pending and shown notifications. Data, settings and saved passwords stay. Run it
# before deleting a portable folder or a preview data folder. The app registers again the next time it starts.
param([switch]$Remove)
$ErrorActionPreference = 'Stop'
if ($Remove) {
    $displayName = 'Deadliner for Windows'
    $appId = 'com.deadliner.windows'
    $previewPrefix = 'com.deadliner.windows.preview.'
    $classes = 'HKCU:\Software\Classes'
    $ids = @()
    if (Test-Path -LiteralPath "$classes\AppUserModelId") {
        $ids = @(Get-ChildItem -LiteralPath "$classes\AppUserModelId" | ForEach-Object { $_.PSChildName } |
            Where-Object { $_ -eq $appId -or $_.StartsWith($previewPrefix, [StringComparison]::OrdinalIgnoreCase) })
    }
    foreach ($id in $ids) {
        try {
            $manager = [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime]
            $notifier = $manager::CreateToastNotifier($id)
            foreach ($toast in @($notifier.GetScheduledToastNotifications())) { $notifier.RemoveFromSchedule($toast) }
            $manager::History.Clear($id)
        } catch {
            Write-Warning "Notifications of $id were not cleared: $($_.Exception.Message)"
        }
        $key = "$classes\AppUserModelId\$id"
        $clsid = (Get-ItemProperty -LiteralPath $key -ErrorAction SilentlyContinue).CustomActivator
        if ($clsid -match '^\{[0-9A-Fa-f-]{36}\}$') {
            Remove-Item -LiteralPath "$classes\CLSID\$clsid" -Recurse -ErrorAction SilentlyContinue
        }
        Remove-Item -LiteralPath $key -Recurse
        Write-Output "Removed notification identity: $id"
    }
    Remove-Item -LiteralPath "$classes\CLSID\{62943AEE-98EA-4EF7-AE19-C88FABB95D3F}" -Recurse -ErrorAction SilentlyContinue
    $programs = [Environment]::GetFolderPath('Programs')
    Get-ChildItem -LiteralPath $programs -Filter "$displayName*.lnk" -File |
        Where-Object { $_.Name -match '^Deadliner for Windows( \([0-9a-f]{32}\))?\.lnk$' } |
        ForEach-Object { Remove-Item -LiteralPath $_.FullName; Write-Output "Removed shortcut: $($_.FullName)" }
    return
}
if (-not [string]::IsNullOrWhiteSpace($env:DEADLINER_DATA_DIR)) {
    Write-Host 'A separate data directory gets no Start Menu shortcut; start it with Deadliner.cmd. The default shortcut was left unchanged.'
    return
}
$root = $PSScriptRoot
$java = Join-Path $root 'runtime\bin\javaw.exe'
foreach ($file in @($java, (Join-Path $root 'launch.args'), (Join-Path $root 'deadliner.ico'))) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Required file missing: $file" }
}

# WScript.Shell writes the path and icon. The shell link's property store holds the toast identity.
if (-not ('DeadlinerShortcut' -as [type])) {
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;

public static class DeadlinerShortcut {
    [ComImport, Guid("00021401-0000-0000-C000-000000000046")]
    private class ShellLink {}
    [StructLayout(LayoutKind.Sequential, Pack=4)]
    private struct PropertyKey {
        internal Guid Format;
        internal uint Id;
    }
    [StructLayout(LayoutKind.Explicit, Size=24)]
    private struct PropVariant {
        [FieldOffset(0)] internal ushort Type;
        [FieldOffset(8)] internal IntPtr Value;
    }
    [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPropertyStore {
        void GetCount(out uint count);
        void GetAt(uint index, out PropertyKey key);
        void GetValue(ref PropertyKey key, out PropVariant value);
        void SetValue(ref PropertyKey key, ref PropVariant value);
        void Commit();
    }

    public static void SetToastIdentity(string path) {
        object link = new ShellLink();
        var value = new PropVariant { Type = 31, Value = Marshal.StringToCoTaskMemUni("com.deadliner.windows") };
        var activator = new PropVariant { Type = 72, Value = Marshal.AllocCoTaskMem(16) };
        try {
            Marshal.StructureToPtr(new Guid("62943AEE-98EA-4EF7-AE19-C88FABB95D3F"), activator.Value, false);
            var file = (IPersistFile)link;
            file.Load(path, 2);
            var store = (IPropertyStore)link;
            var key = new PropertyKey { Format = new Guid("9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3"), Id = 5 };
            store.SetValue(ref key, ref value);
            key.Id = 26;
            store.SetValue(ref key, ref activator);
            store.Commit();
            file.Save(path, true);
        } finally {
            Marshal.FreeCoTaskMem(activator.Value);
            Marshal.FreeCoTaskMem(value.Value);
            Marshal.FinalReleaseComObject(link);
        }
    }
}
'@
}
$programs = [Environment]::GetFolderPath('Programs')
$shortcut = Join-Path $programs 'Deadliner for Windows.lnk'
# Finish the .lnk next to its destination before replacing an existing working shortcut.
$temp = Join-Path $programs ('Deadliner-' + [Guid]::NewGuid().ToString('N') + '.lnk')
try {
    $shell = New-Object -ComObject WScript.Shell
    $link = $shell.CreateShortcut($temp)
    $link.TargetPath = $java
    $link.Arguments = '@launch.args'
    $link.WorkingDirectory = $root
    $link.IconLocation = (Join-Path $root 'deadliner.ico') + ',0'
    $link.Description = 'Deadliner for Windows'
    $link.Save()
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($link)
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($shell)
    [DeadlinerShortcut]::SetToastIdentity($temp)
    if ([IO.File]::Exists($shortcut)) { [IO.File]::Replace($temp, $shortcut, [System.Management.Automation.Language.NullString]::Value) }
    else { [IO.File]::Move($temp, $shortcut) }
    Write-Output "Registered: $shortcut"
} finally {
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp }
}
