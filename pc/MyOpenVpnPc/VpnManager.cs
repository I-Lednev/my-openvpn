using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.NetworkInformation;
using System.Threading;
using System.Threading.Tasks;

namespace MyOpenVpnPc
{
    public sealed class VpnManager : IDisposable
    {
        public event Action<string> Log;
        public bool Connected { get; private set; }
        public int IfaceIndex { get; private set; }

        public static readonly string DataDir = @"C:\ProgramData\MyOpenVPN";
        public static readonly string ConfigDir = Path.Combine(DataDir, "configs");
        public static readonly string IfaceFile = Path.Combine(DataDir, "iface.txt");
        private static readonly string OpenVpnLog = Path.Combine(DataDir, "openvpn.log");
        private static readonly string OpenVpnStatus = Path.Combine(DataDir, "openvpn-status.log");

        private readonly AppInjector _injector;
        private Process _openvpn;
        private string _awgName;
        private string _awgAlias;

        public VpnManager()
        {
            _injector = new AppInjector(Msg);
        }

        private void Msg(string text)
        {
            Log?.Invoke(text);
        }

        public async Task ConnectAsync(Profile profile, List<string> apps)
        {
            await Task.Run(() =>
            {
                Disconnect();
                Directory.CreateDirectory(DataDir);
                Directory.CreateDirectory(ConfigDir);
                var before = NetworkInterface.GetAllNetworkInterfaces()
                    .Select(n => n.Id).ToHashSet();
                if (profile.Type == "awg")
                    ConnectAwg(profile, before);
                else
                    ConnectOpenVpn(profile, before);
                var iface = WaitNewInterface(before, 25000);
                if (iface == null)
                    throw new Exception("VPN-интерфейс не появился. Смотрите журнал.");
                int idx = 0;
                try { idx = iface.GetIPProperties().GetIPv4Properties()?.Index ?? 0; } catch { }
                if (idx == 0)
                {
                    try { idx = iface.GetIPProperties().GetIPv6Properties()?.Index ?? 0; } catch { }
                }
                IfaceIndex = idx;
                File.WriteAllText(IfaceFile, idx.ToString());
                if (profile.Type == "awg" && idx > 0)
                {
                    _awgAlias = iface.Name;
                    SetMetric(iface.Name, 9999);
                }
                _injector.Start(apps);
                Connected = true;
                Msg("VPN подключён: " + iface.Name + " (ifIndex " + idx + ")");
            });
        }

        private void ConnectOpenVpn(Profile profile, HashSet<string> before)
        {
            string runtime = Path.Combine(AppContext.BaseDirectory, "runtime", "openvpn");
            string exe = Path.Combine(runtime, "openvpn.exe");
            if (!File.Exists(exe))
                throw new Exception("Не найден runtime\\openvpn\\openvpn.exe");
            string cfg = Path.Combine(ConfigDir, "openvpn-" + profile.Id + ".ovpn");
            File.WriteAllText(cfg, profile.Config);
            if (File.Exists(OpenVpnLog)) File.Delete(OpenVpnLog);
            if (File.Exists(OpenVpnStatus)) File.Delete(OpenVpnStatus);
            string args = "--config \"" + cfg + "\" --route-nopull --windows-driver wintun " +
                          "--log \"" + OpenVpnLog + "\" --status \"" + OpenVpnStatus +
                          "\" --status-version 2 --verb 3";
            var psi = new ProcessStartInfo(exe, args)
            {
                WorkingDirectory = runtime,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            _openvpn = Process.Start(psi);
            if (_openvpn == null) throw new Exception("Не удалось запустить openvpn.exe");
            var deadline = DateTime.UtcNow.AddSeconds(30);
            while (DateTime.UtcNow < deadline)
            {
                if (_openvpn.HasExited)
                    throw new Exception("OpenVPN завершился. " + ReadLogTail());
                string text = ReadFile(OpenVpnLog);
                if (text.Contains("Initialization Sequence Completed"))
                {
                    Msg("OpenVPN: Initialization Sequence Completed");
                    return;
                }
                if (text.Contains("Exiting due to fatal error") || text.Contains("AUTH_FAILED"))
                    throw new Exception("OpenVPN: " + ReadLogTail());
                Thread.Sleep(400);
            }
            try { _openvpn.Kill(); } catch { }
            throw new Exception("OpenVPN не поднялся за 30 с. " + ReadLogTail());
        }

        private void ConnectAwg(Profile profile, HashSet<string> before)
        {
            string runtime = Path.Combine(AppContext.BaseDirectory, "runtime", "awg");
            string exe = Path.Combine(runtime, "amneziawg.exe");
            if (!File.Exists(exe))
                throw new Exception("Не найден runtime\\awg\\amneziawg.exe");
            string name = "myopenvpn";
            string cfg = Path.Combine(ConfigDir, name + ".conf");
            File.WriteAllText(cfg, profile.Config);
            Run(exe, "/uninstalltunnelservice " + name);
            var res = Run(exe, "/installtunnelservice \"" + cfg + "\"");
            if (res.exit != 0)
                throw new Exception("AmneziaWG: " + res.output.Trim());
            _awgName = name;
            Msg("AmneziaWG: служба установлена");
        }

        private void SetMetric(string alias, int metric)
        {
            Run("netsh", "interface ipv4 set interface \"" + alias + "\" metric=" + metric);
            Run("netsh", "interface ipv6 set interface \"" + alias + "\" metric=" + metric);
        }

        private NetworkInterface WaitNewInterface(HashSet<string> before, int timeoutMs)
        {
            var deadline = DateTime.UtcNow.AddMilliseconds(timeoutMs);
            while (DateTime.UtcNow < deadline)
            {
                foreach (var n in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (before.Contains(n.Id)) continue;
                    if (n.OperationalStatus != OperationalStatus.Up) continue;
                    return n;
                }
                Thread.Sleep(500);
                if (_openvpn != null && _openvpn.HasExited) return null;
            }
            return null;
        }

        public void Disconnect()
        {
            try { _injector.Stop(); } catch { }
            try
            {
                Directory.CreateDirectory(DataDir);
                File.WriteAllText(IfaceFile, "0");
            }
            catch { }
            if (_openvpn != null)
            {
                try { if (!_openvpn.HasExited) _openvpn.Kill(); } catch { }
                try { _openvpn.WaitForExit(3000); } catch { }
                _openvpn = null;
            }
            if (!string.IsNullOrEmpty(_awgName))
            {
                string runtime = Path.Combine(AppContext.BaseDirectory, "runtime", "awg");
                string exe = Path.Combine(runtime, "amneziawg.exe");
                if (File.Exists(exe))
                    Run(exe, "/uninstalltunnelservice " + _awgName);
                _awgName = null;
            }
            if (!string.IsNullOrEmpty(_awgAlias))
            {
                SetMetric(_awgAlias, 25);
                _awgAlias = null;
            }
            IfaceIndex = 0;
            Connected = false;
        }

        private static string ReadFile(string path)
        {
            try
            {
                using var fs = new FileStream(path, FileMode.Open, FileAccess.Read,
                    FileShare.ReadWrite | FileShare.Delete);
                using var sr = new StreamReader(fs);
                return sr.ReadToEnd();
            }
            catch
            {
                return "";
            }
        }

        private static string ReadLogTail()
        {
            string text = ReadFile(OpenVpnLog);
            if (text.Length > 1200) text = text.Substring(text.Length - 1200);
            return text.Trim();
        }

        private static (int exit, string output) Run(string exe, string args)
        {
            try
            {
                var psi = new ProcessStartInfo(exe, args)
                {
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true
                };
                using var p = Process.Start(psi);
                if (p == null) return (-1, "process not started");
                string stdout = p.StandardOutput.ReadToEnd();
                string stderr = p.StandardError.ReadToEnd();
                p.WaitForExit(15000);
                return (p.HasExited ? p.ExitCode : -1, stdout + stderr);
            }
            catch (Exception ex)
            {
                return (-1, ex.Message);
            }
        }

        public void Dispose()
        {
            Disconnect();
            _injector.Dispose();
        }
    }
}
