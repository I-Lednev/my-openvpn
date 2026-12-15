using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Security.Principal;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace MyOpenVpnPc
{
    public sealed class MainForm : Form
    {
        private const string ActivePath = @"C:\ProgramData\MyOpenVPN\active.txt";
        private static readonly Color Bg = Color.FromArgb(0x0B, 0x0F, 0x14);
        private static readonly Color Card = Color.FromArgb(0x14, 0x1C, 0x26);
        private static readonly Color TextColor = Color.FromArgb(0xE7, 0xED, 0xF4);
        private static readonly Color Muted = Color.FromArgb(0x8B, 0x98, 0xA8);
        private static readonly Color Primary = Color.FromArgb(0x4C, 0x9A, 0xFF);
        private static readonly Color Green = Color.FromArgb(0x3D, 0xDC, 0x84);
        private static readonly Color Red = Color.FromArgb(0xFF, 0x5C, 0x5C);

        private readonly List<Profile> _profiles = ProfileStore.Load();
        private string _activeId = "";
        private readonly VpnManager _vpn = new VpnManager();
        private ListView _profilesView;
        private CheckedListBox _appsList;
        private Button _connectBtn;
        private Label _status;
        private TextBox _log;
        private bool _loadingApps;
        private bool _busy;
        private readonly bool _isAdmin = IsAdministrator();

        private static bool IsAdministrator()
        {
            try
            {
                using var id = WindowsIdentity.GetCurrent();
                return new WindowsPrincipal(id).IsInRole(WindowsBuiltInRole.Administrator);
            }
            catch { return false; }
        }

        private sealed class AppEntry
        {
            public string Pattern;
            public string Display;
            public override string ToString() => Display;
        }

        public MainForm()
        {
            Text = "My OpenVPN PC";
            Width = 1000;
            Height = 780;
            MinimumSize = new Size(900, 700);
            BackColor = Bg;
            ForeColor = TextColor;
            Font = new Font("Segoe UI", 9F);
            StartPosition = FormStartPosition.CenterScreen;

            try { Directory.CreateDirectory(VpnManager.DataDir); } catch { }
            try
            {
                if (File.Exists(ActivePath)) _activeId = File.ReadAllText(ActivePath).Trim();
            }
            catch { }
            if (string.IsNullOrEmpty(_activeId) && _profiles.Count > 0)
                _activeId = _profiles[0].Id;

            BuildUi();
            RefreshProfiles();
            RefreshApps();
            UpdateStatus();
            _vpn.Log += msg => BeginInvoke(new Action(() => AppendLog(msg)));
            FormClosing += (s, e) => { try { _vpn.Dispose(); } catch { } };
            if (!_isAdmin)
            {
                AppendLog("Запуск без прав администратора: синхронизация доступна, " +
                          "а для VPN перезапустите MyOpenVPN от имени администратора.");
            }
        }

        private void BuildUi()
        {
            var title = new Label
            {
                Text = "My OpenVPN PC",
                Font = new Font("Segoe UI", 20F, FontStyle.Bold),
                ForeColor = TextColor,
                AutoSize = true,
                Location = new Point(24, 18)
            };
            Controls.Add(title);

            var subtitle = new Label
            {
                Text = "OpenVPN 3 и AmneziaWG 3.1 · только выбранные приложения идут через VPN",
                ForeColor = Muted,
                AutoSize = true,
                Location = new Point(26, 60)
            };
            Controls.Add(subtitle);

            _status = new Label
            {
                Text = "Отключено",
                ForeColor = Muted,
                Font = new Font("Segoe UI", 11F, FontStyle.Bold),
                AutoSize = true,
                Location = new Point(26, 92)
            };
            Controls.Add(_status);

            _connectBtn = new Button
            {
                Text = "Подключить",
                BackColor = Primary,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI", 11F, FontStyle.Bold),
                Size = new Size(220, 44),
                Location = new Point(26, 122)
            };
            _connectBtn.FlatAppearance.BorderSize = 0;
            _connectBtn.Click += async (s, e) => await ToggleConnect();
            Controls.Add(_connectBtn);

            var syncBtn = new Button
            {
                Text = "Синхронизация",
                BackColor = Card,
                ForeColor = TextColor,
                FlatStyle = FlatStyle.Flat,
                Size = new Size(170, 36),
                Location = new Point(784, 126)
            };
            syncBtn.FlatAppearance.BorderColor = Color.FromArgb(0x2A, 0x36, 0x46);
            syncBtn.Click += (s, e) =>
            {
                using var form = new SyncForm(_profiles);
                form.ShowDialog(this);
                RefreshProfiles();
            };
            Controls.Add(syncBtn);

            var profLabel = new Label
            {
                Text = "Профили (активен только один)",
                ForeColor = TextColor,
                Font = new Font("Segoe UI", 10F, FontStyle.Bold),
                AutoSize = true,
                Location = new Point(26, 186)
            };
            Controls.Add(profLabel);

            _profilesView = new ListView
            {
                View = View.Details,
                FullRowSelect = true,
                HideSelection = false,
                MultiSelect = false,
                BackColor = Card,
                ForeColor = TextColor,
                BorderStyle = BorderStyle.FixedSingle,
                Location = new Point(26, 212),
                Size = new Size(450, 200)
            };
            _profilesView.Columns.Add("Название", 300);
            _profilesView.Columns.Add("Движок", 120);
            _profilesView.SelectedIndexChanged += (s, e) => { };
            Controls.Add(_profilesView);

            AddSmallButton("Импорт .ovpn / .conf", 26, 420, 170, ImportProfile);
            AddSmallButton("Активировать", 204, 420, 120, ActivateSelected);
            AddSmallButton("Удалить", 332, 420, 100, DeleteSelected);

            var appsLabel = new Label
            {
                Text = "Приложения через VPN (остальные — напрямую)",
                ForeColor = TextColor,
                Font = new Font("Segoe UI", 10F, FontStyle.Bold),
                AutoSize = true,
                Location = new Point(510, 186)
            };
            Controls.Add(appsLabel);

            _appsList = new CheckedListBox
            {
                BackColor = Card,
                ForeColor = TextColor,
                BorderStyle = BorderStyle.FixedSingle,
                CheckOnClick = true,
                Location = new Point(510, 212),
                Size = new Size(450, 200)
            };
            _appsList.ItemCheck += (s, e) =>
            {
                if (_loadingApps) return;
                BeginInvoke(new Action(SaveAppsFromList));
            };
            Controls.Add(_appsList);

            AddSmallButton("Обновить список", 510, 420, 150, RefreshApps);
            AddSmallButton("Добавить .exe", 668, 420, 130, AddAppExe);

            var logLabel = new Label
            {
                Text = "Журнал",
                ForeColor = TextColor,
                Font = new Font("Segoe UI", 10F, FontStyle.Bold),
                AutoSize = true,
                Location = new Point(26, 466)
            };
            Controls.Add(logLabel);

            _log = new TextBox
            {
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(0x0F, 0x15, 0x1D),
                ForeColor = Color.FromArgb(0xC5, 0xD0, 0xDD),
                BorderStyle = BorderStyle.FixedSingle,
                Location = new Point(26, 492),
                Size = new Size(934, 230),
                Font = new Font("Consolas", 9F)
            };
            Controls.Add(_log);
        }

        private void AddSmallButton(string text, int x, int y, int w, Action onClick)
        {
            var b = new Button
            {
                Text = text,
                BackColor = Color.FromArgb(0x1B, 0x26, 0x33),
                ForeColor = TextColor,
                FlatStyle = FlatStyle.Flat,
                Size = new Size(w, 32),
                Location = new Point(x, y)
            };
            b.FlatAppearance.BorderColor = Color.FromArgb(0x2A, 0x36, 0x46);
            b.Click += (s, e) => onClick();
            Controls.Add(b);
        }

        private Profile ActiveProfile => _profiles.FirstOrDefault(p => p.Id == _activeId);

        private void RefreshProfiles()
        {
            _profilesView.Items.Clear();
            foreach (var p in _profiles)
            {
                var item = new ListViewItem(p.Name);
                item.SubItems.Add(p.Type == "awg" ? "AmneziaWG" : "OpenVPN");
                item.Tag = p.Id;
                if (p.Id == _activeId) item.BackColor = Color.FromArgb(0x18, 0x2B, 0x44);
                _profilesView.Items.Add(item);
            }
            if (ActiveProfile == null && _profiles.Count > 0)
            {
                _activeId = _profiles[0].Id;
            }
        }

        private void UpdateStatus()
        {
            if (_vpn.Connected)
            {
                var p = ActiveProfile;
                _status.Text = "Подключено · " + (p?.Name ?? "") +
                               (p == null ? "" : " · " + (p.Type == "awg" ? "AmneziaWG" : "OpenVPN"));
                _status.ForeColor = Green;
                _connectBtn.Text = "Отключить";
                _connectBtn.BackColor = Red;
            }
            else
            {
                var p = ActiveProfile;
                _status.Text = p == null
                    ? "Отключено · профиль не выбран"
                    : "Отключено · активный профиль: " + p.Name + " (" +
                      (p.Type == "awg" ? "AmneziaWG" : "OpenVPN") + ")";
                _status.ForeColor = Muted;
                _connectBtn.Text = "Подключить";
                _connectBtn.BackColor = Primary;
            }
        }

        private void AppendLog(string text)
        {
            _log.AppendText("[" + DateTime.Now.ToString("HH:mm:ss") + "] " + text + Environment.NewLine);
        }

        private void ImportProfile()
        {
            using var dlg = new OpenFileDialog
            {
                Filter = "Конфиги VPN (*.ovpn;*.conf)|*.ovpn;*.conf|Все файлы (*.*)|*.*",
                Title = "Выберите .ovpn или AmneziaWG .conf"
            };
            if (dlg.ShowDialog(this) != DialogResult.OK) return;
            string text;
            try { text = File.ReadAllText(dlg.FileName); }
            catch (Exception ex) { MessageBox.Show(this, "Не удалось прочитать файл: " + ex.Message); return; }
            string type = ProfileStore.DetectType(text);
            if (type == "awg")
            {
                if (!text.Contains("[Interface]") || !text.Contains("[Peer]"))
                {
                    MessageBox.Show(this, "Это не похоже на AmneziaWG-конфиг.");
                    return;
                }
            }
            else if (!text.Contains("remote ") && !text.Contains("client"))
            {
                MessageBox.Show(this, "Это не похоже на OpenVPN-конфиг (нет remote/client).");
                return;
            }
            string name = Path.GetFileNameWithoutExtension(dlg.FileName);
            var added = ProfileStore.Add(_profiles, name, text);
            _activeId = added.Id;
            SaveActive();
            RefreshProfiles();
            UpdateStatus();
            AppendLog("Импортирован профиль «" + added.Name + "» (" + (added.Type == "awg" ? "AmneziaWG" : "OpenVPN") + ")");
        }

        private void SaveActive()
        {
            try { File.WriteAllText(ActivePath, _activeId ?? ""); } catch { }
        }

        private Profile SelectedProfile()
        {
            if (_profilesView.SelectedItems.Count == 0) return null;
            string id = _profilesView.SelectedItems[0].Tag as string;
            return _profiles.FirstOrDefault(p => p.Id == id);
        }

        private void ActivateSelected()
        {
            var p = SelectedProfile();
            if (p == null) return;
            _activeId = p.Id;
            SaveActive();
            RefreshProfiles();
            UpdateStatus();
        }

        private void DeleteSelected()
        {
            var p = SelectedProfile();
            if (p == null) return;
            if (MessageBox.Show(this, "Удалить профиль «" + p.Name + "»?", "My OpenVPN",
                    MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            if (_vpn.Connected) { _vpn.Disconnect(); }
            ProfileStore.Delete(_profiles, p.Id);
            if (_activeId == p.Id) _activeId = _profiles.Count > 0 ? _profiles[0].Id : "";
            SaveActive();
            RefreshProfiles();
            UpdateStatus();
        }

        private void RefreshApps()
        {
            _loadingApps = true;
            var saved = ProfileStore.LoadApps();
            var entries = new Dictionary<string, AppEntry>(StringComparer.OrdinalIgnoreCase);
            foreach (var p in saved)
            {
                if (string.IsNullOrWhiteSpace(p)) continue;
                string display = p.IndexOf('\\') >= 0 ? Path.GetFileName(p) : p;
                entries[p] = new AppEntry { Pattern = p, Display = display };
            }
            try
            {
                foreach (var proc in Process.GetProcesses())
                {
                    string exe = null;
                    try { exe = proc.MainModule?.FileName; } catch { }
                    if (string.IsNullOrEmpty(exe)) continue;
                    string file = Path.GetFileName(exe);
                    if (!entries.ContainsKey(file))
                        entries[file] = new AppEntry { Pattern = file, Display = file };
                }
            }
            catch { }
            _appsList.Items.Clear();
            foreach (var e in entries.Values.OrderBy(x => x.Display, StringComparer.OrdinalIgnoreCase))
            {
                int idx = _appsList.Items.Add(e);
                _appsList.SetItemChecked(idx, saved.Any(s =>
                    string.Equals(s, e.Pattern, StringComparison.OrdinalIgnoreCase)));
            }
            _loadingApps = false;
        }

        private void SaveAppsFromList()
        {
            var apps = new List<string>();
            foreach (var item in _appsList.CheckedItems)
            {
                if (item is AppEntry e) apps.Add(e.Pattern);
            }
            ProfileStore.SaveApps(apps);
        }

        private void AddAppExe()
        {
            using var dlg = new OpenFileDialog
            {
                Filter = "Программы (*.exe)|*.exe",
                Title = "Выберите приложение, которое пойдёт через VPN"
            };
            if (dlg.ShowDialog(this) != DialogResult.OK) return;
            string path = dlg.FileName;
            var saved = ProfileStore.LoadApps();
            if (!saved.Any(s => string.Equals(s, path, StringComparison.OrdinalIgnoreCase)))
            {
                saved.Add(path);
                ProfileStore.SaveApps(saved);
            }
            RefreshApps();
        }

        private async Task ToggleConnect()
        {
            if (_busy) return;
            if (!_vpn.Connected && !_isAdmin)
            {
                MessageBox.Show(this,
                    "Для подключения VPN нужны права администратора.\n" +
                    "Закройте приложение и запустите MyOpenVPN от имени администратора " +
                    "(правый клик по ярлыку → «Запуск от имени администратора»).",
                    "My OpenVPN", MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }
            if (_vpn.Connected)
            {
                _busy = true;
                try
                {
                    await Task.Run(() => _vpn.Disconnect());
                    AppendLog("VPN отключён — весь трафик идёт напрямую");
                }
                finally
                {
                    _busy = false;
                    UpdateStatus();
                }
                return;
            }
            var profile = ActiveProfile;
            if (profile == null)
            {
                MessageBox.Show(this, "Сначала импортируйте .ovpn или AmneziaWG .conf.");
                return;
            }
            var apps = new List<string>();
            foreach (var item in _appsList.CheckedItems)
                if (item is AppEntry e) apps.Add(e.Pattern);
            if (apps.Count == 0)
            {
                if (MessageBox.Show(this,
                        "Ни одно приложение не выбрано. VPN поднимется, но трафик приложений " +
                        "пойдёт напрямую. Продолжить?",
                        "My OpenVPN", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes)
                    return;
            }
            _busy = true;
            _connectBtn.Enabled = false;
            _status.Text = "Подключение…";
            _status.ForeColor = Color.FromArgb(0xF5, 0xA6, 0x23);
            AppendLog("Подключение к «" + profile.Name + "» (" + (profile.Type == "awg" ? "AmneziaWG" : "OpenVPN") + ")…");
            try
            {
                await _vpn.ConnectAsync(profile, apps);
                AppendLog("Готово. Выбранные приложения используют VPN-интерфейс.");
            }
            catch (Exception ex)
            {
                AppendLog("ОШИБКА: " + ex.Message);
                MessageBox.Show(this, ex.Message, "Не удалось подключиться",
                    MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
            finally
            {
                _busy = false;
                _connectBtn.Enabled = true;
                UpdateStatus();
            }
        }
    }
}
