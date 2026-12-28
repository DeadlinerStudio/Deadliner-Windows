/*
 * Deadliner for Windows as one file. The portable ZIP is appended to this program (scripts/package_exe.py).
 * First start: unpack it to %LOCALAPPDATA%\Programs\Deadliner-Windows for the current user, no administrator rights,
 * then start the app. Later starts only start the app. A different version replaces the folder.
 * The user's data is in %LOCALAPPDATA%\Deadliner and is never touched here.
 */
#define WIN32_LEAN_AND_MEAN
#define _WIN32_WINNT 0x0A00
#include <windows.h>
#include <commctrl.h>
#include <shellapi.h>
#include <shlobj.h>
#include <shlwapi.h>
#include <stdio.h>
#include "payload.h"

#define PATHS 1024
#define TITLE L"Deadliner for Windows"
#define MARKER L".deadliner-package"
#define WM_STEP (WM_APP + 1)

static wchar_t root[PATHS], fresh[PATHS], old[PATHS], javaw[PATHS], problem[2048];
static Payload payload;
static HWND window, bar, label;
static BOOL chinese;

static const wchar_t *say(const wchar_t *zh, const wchar_t *en) { return chinese ? zh : en; }

static BOOL fail(const wchar_t *what, const wchar_t *path, DWORD error) {
    wchar_t reason[512] = L"";
    if (error) FormatMessageW(FORMAT_MESSAGE_FROM_SYSTEM | FORMAT_MESSAGE_IGNORE_INSERTS, NULL, error, 0, reason, 512, NULL);
    _snwprintf(problem, 2047, L"%ls\n\n%ls\n%ls", what, path ? path : L"", reason);
    return FALSE;
}

static BOOL exists(const wchar_t *path) { return GetFileAttributesW(path) != INVALID_FILE_ATTRIBUTES; }

static BOOL join(wchar_t *out, const wchar_t *dir, const wchar_t *name) {
    int n = _snwprintf(out, PATHS, L"%ls\\%ls", dir, name);
    if (n > 0 && n < PATHS) return TRUE;
    out[0] = 0;
    return FALSE;
}

/* Deletes a folder tree. A link inside is removed as a link; its target stays. */
static BOOL remove_tree(const wchar_t *dir) {
    wchar_t path[PATHS];
    WIN32_FIND_DATAW f;
    DWORD own = GetFileAttributesW(dir);
    if (own == INVALID_FILE_ATTRIBUTES) return TRUE;
    if (!(own & FILE_ATTRIBUTE_REPARSE_POINT) && join(path, dir, L"*")) {
        HANDLE h = FindFirstFileW(path, &f);
        if (h != INVALID_HANDLE_VALUE) {
            do {
                if (!wcscmp(f.cFileName, L".") || !wcscmp(f.cFileName, L"..") || !join(path, dir, f.cFileName)) continue;
                if (f.dwFileAttributes & FILE_ATTRIBUTE_READONLY) SetFileAttributesW(path, FILE_ATTRIBUTE_NORMAL);
                if (f.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) remove_tree(path); else DeleteFileW(path);
            } while (FindNextFileW(h, &f));
            FindClose(h);
        }
    }
    return RemoveDirectoryW(dir);
}

/* Virus scanners hold new files open for a moment, so try again for a while. */
static BOOL move_dir(const wchar_t *from, const wchar_t *to, int seconds) {
    for (int i = 0; ; i++) {
        if (MoveFileExW(from, to, 0)) return TRUE;
        DWORD error = GetLastError();
        if (i == seconds * 4 || (error != ERROR_ACCESS_DENIED && error != ERROR_SHARING_VIOLATION)) { SetLastError(error); return FALSE; }
        Sleep(250);
    }
}

static BOOL write_file(const wchar_t *path, const void *data, DWORD size) {
    DWORD done = 0, error = 0;
    HANDLE h = CreateFileW(path, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (h == INVALID_HANDLE_VALUE) return FALSE;
    if (!WriteFile(h, data, size, &done, NULL) || done != size) { error = GetLastError(); if (!error) error = ERROR_DISK_FULL; }
    if (!CloseHandle(h) && !error) error = GetLastError();
    SetLastError(error);
    return !error;
}

static BOOL installed(const char *id) {
    wchar_t path[PATHS];
    char have[64] = "";
    DWORD n = 0;
    if (!exists(javaw) || !join(path, root, MARKER)) return FALSE;
    HANDLE h = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL);
    if (h == INVALID_HANDLE_VALUE) return FALSE;
    if (!ReadFile(h, have, sizeof have - 1, &n, NULL)) n = 0;
    CloseHandle(h);
    have[n] = 0;
    return !strcmp(have, id);
}

static BOOL unpack(const char *id) {
    size_t pos = payload.cd;
    uint64_t written = 0;
    wchar_t path[PATHS], name[512];
    if (exists(fresh) && !remove_tree(fresh))
        return fail(say(L"上次没装完的文件夹删不掉。", L"An unfinished earlier installation could not be removed."), fresh, GetLastError());
    int made = SHCreateDirectoryExW(NULL, fresh, NULL);
    if (made != ERROR_SUCCESS) return fail(say(L"建不了程序文件夹。", L"The program folder could not be created."), fresh, (DWORD)made);
    for (unsigned i = 0; i < payload.count; i++) {
        Entry e;
        if (!payload_entry(&payload, &pos, &e))
            return fail(say(L"这个文件不完整，请重新拷贝一份。", L"This file is damaged. Copy it again."), NULL, 0);
        MultiByteToWideChar(CP_UTF8, 0, e.name, -1, name, 512);
        for (wchar_t *c = name; *c; c++) if (*c == L'/') *c = L'\\';
        if (!join(path, fresh, name)) return fail(say(L"路径太长。", L"The path is too long."), name, 0);
        for (wchar_t *c = path + wcslen(fresh) + 1; *c; c++) if (*c == L'\\') { *c = 0; CreateDirectoryW(path, NULL); *c = L'\\'; }
        uint8_t *data = payload_read(&e);
        if (!data) return fail(say(L"这个文件不完整，请重新拷贝一份。", L"This file is damaged. Copy it again."), name, 0);
        BOOL ok = write_file(path, data, e.size);
        DWORD error = GetLastError();
        free(data);
        if (!ok) return fail(say(L"写不了程序文件。", L"A program file could not be written."), path, error);
        written += e.size;
        PostMessageW(window, WM_STEP, (WPARAM)(written * 1000 / (payload.total ? payload.total : 1)), 0);
    }
    if (!join(path, fresh, MARKER) || !write_file(path, id, (DWORD)strlen(id)))
        return fail(say(L"写不了程序文件。", L"A program file could not be written."), path, GetLastError());
    return TRUE;
}

static BOOL install(const char *id) {
    wchar_t mark[PATHS];
    BOOL update = exists(root);
    if (update && (!join(mark, root, MARKER) || !exists(mark)) && !PathIsDirectoryEmptyW(root))
        return fail(say(L"这个文件夹已经存在，但不是本程序建的。请先把它移走，再重新打开。",
            L"This folder exists but was not made by this program. Move it away and open the program again."), root, 0);
    if (!unpack(id)) return FALSE;
    if (exists(old) && !remove_tree(old))
        return fail(say(L"旧版本的文件夹删不掉。请退出 Deadliner（托盘图标 → 退出）后重试。",
            L"The previous version could not be removed. Quit Deadliner from the tray and try again."), old, GetLastError());
    if (update && !move_dir(root, old, 5))
        return fail(say(L"Deadliner 正在运行，换不了版本。请从托盘图标退出后重试；托盘里没有图标时，关掉在这个文件夹里打开的窗口，或在任务管理器里结束 javaw.exe。",
            L"Deadliner is running, so it cannot be replaced. Quit it from the tray and try again. If there is no tray icon, close windows opened in this folder or end javaw.exe in Task Manager."), root, GetLastError());
    if (!move_dir(fresh, root, 60)) {
        DWORD error = GetLastError();
        if (update) move_dir(old, root, 5);
        return fail(say(L"程序文件夹放不到位。", L"The program folder could not be put in place."), root, error);
    }
    remove_tree(old);
    return TRUE;
}

static DWORD WINAPI install_thread(void *id) {
    BOOL ok = install(id);
    if (!ok) remove_tree(fresh);
    PostMessageW(window, WM_CLOSE, 0, 0);
    return ok;
}

static LRESULT CALLBACK window_proc(HWND w, UINT message, WPARAM a, LPARAM b) {
    if (message == WM_STEP) { SendMessageW(bar, PBM_SETPOS, a, 0); return 0; }
    if (message == WM_DESTROY) { PostQuitMessage(0); return 0; }
    return DefWindowProcW(w, message, a, b);
}

/* A small window with a progress bar, without a close button: unpacking takes seconds. */
static BOOL open_window(HINSTANCE self) {
    INITCOMMONCONTROLSEX controls = {sizeof controls, ICC_PROGRESS_CLASS | ICC_STANDARD_CLASSES};
    InitCommonControlsEx(&controls);
    WNDCLASSW c = {0};
    c.lpfnWndProc = window_proc; c.hInstance = self; c.lpszClassName = L"DeadlinerSetup";
    c.hIcon = LoadIconW(self, MAKEINTRESOURCEW(1)); c.hCursor = LoadCursorW(NULL, (LPCWSTR)IDC_ARROW);
    c.hbrBackground = (HBRUSH)(COLOR_BTNFACE + 1);
    RegisterClassW(&c);
    HDC screen = GetDC(NULL);
    int dpi = GetDeviceCaps(screen, LOGPIXELSX);
    ReleaseDC(NULL, screen);
#define PX(v) MulDiv(v, dpi, 96)
    RECT r = {0, 0, PX(380), PX(92)};
    DWORD style = WS_CAPTION;
    AdjustWindowRect(&r, style, FALSE);
    int w = r.right - r.left, h = r.bottom - r.top;
    window = CreateWindowExW(0, c.lpszClassName, TITLE, style, (GetSystemMetrics(SM_CXSCREEN) - w) / 2,
        (GetSystemMetrics(SM_CYSCREEN) - h) / 2, w, h, NULL, NULL, self, NULL);
    if (!window) return FALSE;
    label = CreateWindowExW(0, L"STATIC", say(L"正在安装，只需几秒…", L"Installing. This takes a few seconds…"), WS_CHILD | WS_VISIBLE,
        PX(20), PX(18), PX(340), PX(24), window, NULL, self, NULL);
    bar = CreateWindowExW(0, PROGRESS_CLASSW, NULL, WS_CHILD | WS_VISIBLE, PX(20), PX(50), PX(340), PX(16), window, NULL, self, NULL);
    NONCLIENTMETRICSW metrics = {0};
    metrics.cbSize = sizeof metrics;
    if (SystemParametersInfoW(SPI_GETNONCLIENTMETRICS, sizeof metrics, &metrics, 0))
        SendMessageW(label, WM_SETFONT, (WPARAM)CreateFontIndirectW(&metrics.lfMessageFont), TRUE);
    SendMessageW(bar, PBM_SETRANGE32, 0, 1000);
    ShowWindow(window, SW_SHOW);
    UpdateWindow(window);
    return TRUE;
}

/* After a failed start the next one unpacks again, in case a program file is damaged or was removed. */
static void reinstall_next_time(void) {
    wchar_t path[PATHS];
    if (join(path, root, MARKER)) write_file(path, "", 0);
}

static BOOL start(void) {
    wchar_t *command = malloc(32768 * sizeof *command);
    STARTUPINFOW si = {0};
    si.cb = sizeof si;
    PROCESS_INFORMATION pi;
    if (!command) return fail(say(L"内存不足。", L"Out of memory."), NULL, 0);
    /* A second start only wakes the running app, which may come forward only if this program passes its right on. */
    AllowSetForegroundWindow(ASFW_ANY);
    int n = _snwprintf(command, 32767, L"\"%ls\" @launch.args %ls", javaw, PathGetArgsW(GetCommandLineW()));
    BOOL ok = n > 0 && n < 32767 && CreateProcessW(javaw, command, NULL, NULL, FALSE, 0, NULL, root, &si, &pi);
    DWORD error = GetLastError(), code = 0;
    free(command);
    if (!ok) reinstall_next_time();
    if (!ok) return fail(say(L"启动不了 Deadliner。", L"Deadliner could not be started."), javaw, error);
    CloseHandle(pi.hThread);
    /* The app has no console: without this check, a failure while starting would look as if nothing happened. */
    if (WaitForSingleObject(pi.hProcess, 20000) == WAIT_OBJECT_0) GetExitCodeProcess(pi.hProcess, &code);
    CloseHandle(pi.hProcess);
    if (!code) return TRUE;
    reinstall_next_time();
    wchar_t what[256];
    _snwprintf(what, 255, say(L"Deadliner 启动后马上退出了（代码 %lu）。排查方法见这个文件夹里的 README.txt 第五节。",
        L"Deadliner quit right after starting (code %lu). See README.txt in this folder."), code);
    what[255] = 0;
    return fail(what, root, 0);
}

static BOOL run(HINSTANCE self) {
    wchar_t me[PATHS], *local = NULL;
    LARGE_INTEGER size;
    char id[64];
    DWORD length = GetModuleFileNameW(NULL, me, PATHS);
    if (!length || length == PATHS)
        return fail(say(L"路径太长。", L"The path is too long."), NULL, 0);
    HANDLE file = CreateFileW(me, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL), map = NULL;
    const uint8_t *bytes = NULL;
    if (file != INVALID_HANDLE_VALUE && GetFileSizeEx(file, &size) && (map = CreateFileMappingW(file, NULL, PAGE_READONLY, 0, 0, NULL)))
        bytes = MapViewOfFile(map, FILE_MAP_READ, 0, 0, 0);
    if (!bytes) return fail(say(L"读不了这个文件。", L"This file could not be read."), me, GetLastError());
    if (!payload_open(&payload, bytes, (size_t)size.QuadPart))
        return fail(say(L"这个文件不完整，请重新拷贝一份。", L"This file is damaged. Copy it again."), me, 0);
    snprintf(id, sizeof id, "%08x-%u-%llu", (unsigned)payload.id, payload.count, (unsigned long long)payload.total);

    HRESULT hr = SHGetKnownFolderPath(&FOLDERID_LocalAppData, 0, NULL, &local);
    if (FAILED(hr)) return fail(say(L"找不到当前用户的程序文件夹。", L"The current user's program folder was not found."), NULL, (DWORD)hr);
    BOOL fits = join(root, local, L"Programs\\Deadliner-Windows") && join(fresh, local, L"Programs\\.deadliner-setup-new") &&
        join(old, local, L"Programs\\.deadliner-setup-old") && join(javaw, root, L"runtime\\bin\\javaw.exe");
    CoTaskMemFree(local);
    /* 150 characters are left for the longest name in the package; the Java runtime opens its files with short paths. */
    if (!fits || wcslen(root) > 100) return fail(say(L"路径太长。", L"The path is too long."), root, 0);
    BOOL lossy = FALSE;
    WideCharToMultiByte(CP_ACP, WC_NO_BEST_FIT_CHARS, root, -1, NULL, 0, NULL, &lossy);
    if (lossy) return fail(say(L"用户文件夹的名字里有系统区域设置不支持的字符，Java 读不了。请在 Windows 的「管理语言设置 → 更改系统区域设置」里选「中文(简体，中国)」，重启后再打开。",
        L"Your user folder has characters the system locale does not support, so Java cannot read it. Change the system locale (language for non-Unicode programs) to match, restart and try again."), root, 0);

    HANDLE once = CreateMutexW(NULL, FALSE, L"Local\\DeadlinerWindowsSetup");   /* a second double-click waits for the first */
    if (once) WaitForSingleObject(once, INFINITE);
    BOOL ok = installed(id);
    if (!ok) {
        MSG m;
        DWORD done = 0;
        if (!open_window(self)) return fail(say(L"打不开窗口。", L"The window could not be opened."), NULL, GetLastError());
        HANDLE worker = CreateThread(NULL, 0, install_thread, id, 0, NULL);
        if (!worker) return fail(say(L"内存不足。", L"Out of memory."), NULL, GetLastError());
        while (GetMessageW(&m, NULL, 0, 0) > 0) { TranslateMessage(&m); DispatchMessageW(&m); }
        WaitForSingleObject(worker, INFINITE);
        GetExitCodeThread(worker, &done);
        CloseHandle(worker);
        ok = (BOOL)done;
    }
    if (once) { ReleaseMutex(once); CloseHandle(once); }
    return ok && start();
}

int WINAPI wWinMain(HINSTANCE self, HINSTANCE before, PWSTR args, int show) {
    (void)before; (void)args; (void)show;
    chinese = PRIMARYLANGID(GetUserDefaultUILanguage()) == LANG_CHINESE;
    if (run(self)) return 0;
    MessageBoxW(NULL, problem, TITLE, MB_ICONERROR | MB_OK | MB_SETFOREGROUND);
    return 1;
}
