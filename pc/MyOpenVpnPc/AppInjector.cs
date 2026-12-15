using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;

namespace MyOpenVpnPc
{
    public sealed class AppInjector : IDisposable
    {
        private readonly Action<string> _log;
        private readonly string _hookDll;
        private List<string> _patterns = new List<string>();
        private readonly HashSet<int> _injected = new HashSet<int>();
        private System.Threading.Timer _timer;
        private int _busy;

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr OpenProcess(uint access, bool inherit, int pid);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr VirtualAllocEx(IntPtr proc, IntPtr addr, uint size,
            uint allocType, uint protect);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool VirtualFreeEx(IntPtr proc, IntPtr addr, uint size, uint freeType);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool WriteProcessMemory(IntPtr proc, IntPtr addr, byte[] data,
            uint size, out IntPtr written);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr CreateRemoteThread(IntPtr proc, IntPtr attrs, uint stack,
            IntPtr start, IntPtr param, uint flags, out uint tid);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern uint WaitForSingleObject(IntPtr handle, uint ms);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool GetExitCodeThread(IntPtr thread, out uint code);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool CloseHandle(IntPtr handle);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr GetModuleHandleW(string name);
        [DllImport("kernel32.dll", CharSet = CharSet.Ansi, SetLastError = true)]
        private static extern IntPtr GetProcAddress(IntPtr module, string name);

        public AppInjector(Action<string> log)
        {
            _log = log;
            _hookDll = Path.Combine(AppContext.BaseDirectory, "hook64.dll");
        }

        public void Start(List<string> patterns)
        {
            _patterns = patterns
                .Where(p => !string.IsNullOrWhiteSpace(p))
                .Select(p => p.Trim().ToLowerInvariant())
                .Distinct()
                .ToList();
            _injected.Clear();
            _timer?.Dispose();
            _timer = new System.Threading.Timer(_ => Tick(), null, 0, 1000);
        }

        public void Stop()
        {
            _timer?.Dispose();
            _timer = null;
            _patterns = new List<string>();
            _injected.Clear();
        }

        private void Tick()
        {
            if (Interlocked.Exchange(ref _busy, 1) != 0) return;
            try
            {
                if (!File.Exists(_hookDll)) return;
                var procs = Process.GetProcesses();
                var alive = new HashSet<int>();
                foreach (var proc in procs)
                {
                    int pid = proc.Id;
                    string exe = null;
                    try { exe = proc.MainModule?.FileName; } catch { }
                    if (string.IsNullOrEmpty(exe)) continue;
                    alive.Add(pid);
                    if (_injected.Contains(pid)) continue;
                    string full = exe.ToLowerInvariant();
                    string file = Path.GetFileName(exe).ToLowerInvariant();
                    if (!_patterns.Any(p => p == full || p == file)) continue;
                    if (Inject(pid))
                    {
                        _injected.Add(pid);
                        _log("Hook установлен: " + Path.GetFileName(exe) + " (PID " + pid + ")");
                    }
                }
                _injected.RemoveWhere(pid => !alive.Contains(pid));
            }
            catch (Exception ex)
            {
                _log("Injector: " + ex.Message);
            }
            finally
            {
                Interlocked.Exchange(ref _busy, 0);
            }
        }

        private bool Inject(int pid)
        {
            IntPtr proc = OpenProcess(0x001F0FFF, false, pid);
            if (proc == IntPtr.Zero) return false;
            IntPtr mem = IntPtr.Zero;
            IntPtr thread = IntPtr.Zero;
            try
            {
                byte[] pathBytes = System.Text.Encoding.Unicode.GetBytes(_hookDll + "\0");
                mem = VirtualAllocEx(proc, IntPtr.Zero, (uint)pathBytes.Length, 0x3000, 0x04);
                if (mem == IntPtr.Zero) return false;
                if (!WriteProcessMemory(proc, mem, pathBytes, (uint)pathBytes.Length, out _)) return false;
                IntPtr loadLibrary = GetProcAddress(GetModuleHandleW("kernel32.dll"), "LoadLibraryW");
                if (loadLibrary == IntPtr.Zero) return false;
                thread = CreateRemoteThread(proc, IntPtr.Zero, 0, loadLibrary, mem, 0, out _);
                if (thread == IntPtr.Zero) return false;
                WaitForSingleObject(thread, 4000);
                GetExitCodeThread(thread, out uint code);
                return code != 0;
            }
            finally
            {
                if (thread != IntPtr.Zero) CloseHandle(thread);
                if (mem != IntPtr.Zero) VirtualFreeEx(proc, mem, 0, 0x8000);
                CloseHandle(proc);
            }
        }

        public void Dispose() => Stop();
    }
}
