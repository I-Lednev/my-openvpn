#include <winsock2.h>
#include <ws2tcpip.h>
#include <ws2ipdef.h>
#include <windows.h>
#include <stdlib.h>
#include "MinHook.h"

typedef SOCKET (WSAAPI *WSASocketW_t)(int, int, int, LPWSAPROTOCOL_INFOW, DWORD, DWORD);
typedef SOCKET (WSAAPI *socket_t)(int, int, int);

static WSASocketW_t real_WSASocketW = NULL;
static socket_t real_socket = NULL;

static int read_ifindex(void) {
    static DWORD last = 0;
    static int idx = 0;
    DWORD now = GetTickCount();
    if (now - last < 500) return idx;
    last = now;
    HANDLE h = CreateFileA("C:\\ProgramData\\MyOpenVPN\\iface.txt",
                           GENERIC_READ,
                           FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                           NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (h == INVALID_HANDLE_VALUE) {
        idx = 0;
        return 0;
    }
    char buf[32];
    DWORD n = 0;
    ZeroMemory(buf, sizeof(buf));
    ReadFile(h, buf, sizeof(buf) - 1, &n, NULL);
    CloseHandle(h);
    idx = atoi(buf);
    if (idx < 0) idx = 0;
    return idx;
}

static void apply_if(SOCKET s, int af) {
    int idx = read_ifindex();
    if (idx <= 0 || s == INVALID_SOCKET) return;
    DWORD v = htonl((DWORD)idx);
    if (af == AF_INET) {
        setsockopt(s, IPPROTO_IP, IP_UNICAST_IF, (const char *)&v, sizeof(v));
    } else if (af == AF_INET6) {
        setsockopt(s, IPPROTO_IPV6, IPV6_UNICAST_IF, (const char *)&v, sizeof(v));
    } else {
        setsockopt(s, IPPROTO_IP, IP_UNICAST_IF, (const char *)&v, sizeof(v));
        setsockopt(s, IPPROTO_IPV6, IPV6_UNICAST_IF, (const char *)&v, sizeof(v));
    }
}

static SOCKET WSAAPI hook_WSASocketW(int af, int type, int protocol,
                                     LPWSAPROTOCOL_INFOW info, DWORD group,
                                     DWORD flags) {
    SOCKET s = real_WSASocketW(af, type, protocol, info, group, flags);
    apply_if(s, af);
    return s;
}

static SOCKET WSAAPI hook_socket(int af, int type, int protocol) {
    SOCKET s = real_socket(af, type, protocol);
    apply_if(s, af);
    return s;
}

static DWORD WINAPI init_thread(LPVOID unused) {
    (void)unused;
    HMODULE ws = GetModuleHandleW(L"ws2_32.dll");
    if (!ws) return 0;
    if (MH_Initialize() != MH_OK) return 0;
    void *target = (void *)GetProcAddress(ws, "WSASocketW");
    if (target && MH_CreateHook(target, (LPVOID)hook_WSASocketW,
                                (LPVOID *)&real_WSASocketW) == MH_OK) {
        MH_EnableHook(target);
    }
    target = (void *)GetProcAddress(ws, "socket");
    if (target && MH_CreateHook(target, (LPVOID)hook_socket,
                                (LPVOID *)&real_socket) == MH_OK) {
        MH_EnableHook(target);
    }
    return 0;
}

BOOL WINAPI DllMain(HINSTANCE instance, DWORD reason, LPVOID reserved) {
    (void)reserved;
    if (reason == DLL_PROCESS_ATTACH) {
        DisableThreadLibraryCalls(instance);
        HANDLE t = CreateThread(NULL, 0, init_thread, NULL, 0, NULL);
        if (t) CloseHandle(t);
    }
    return TRUE;
}
