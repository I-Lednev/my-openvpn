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
            try { Icon = System.Drawing.Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
            AutoScaleMode = AutoScaleMode.Dpi;
            AutoScaleDimensions = new SizeF(96F, 96F);
            AutoScroll = true;
            BackColor = Bg;
            ForeColor = TextColor;
            Font = new Font("Segoe UI", 9F);
            StartPosition = FormStartPosition.CenterScreen;
            MinimumSize = new Size(720, 540);

            float scale = 1f;
            try { using var g = CreateGraphics(); scale = g.DpiX / 96f; } catch { }
            if (scale <= 0) scale = 1f;
            var wa = Screen.PrimaryScreen.WorkingArea;
            Width = Math.Max(720, Math.Min(1000, (int)(wa.Width / scale) - 24));
            Height = Math.Max(540, Math.Min(760, (int)(wa.Height / scale) - 24));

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
            var root = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                ColumnCount = 1,
                RowCount = 4,
                BackColor = Bg,
                Padding = new Padding(18, 10, 18, 14)
            };
            root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 54F));
            root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 46F));
            Controls.Add(root);

            // Header
            var header = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                AutoSize = true,
                ColumnCount = 2,
                RowCount = 1,
                Margin = new Padding(0)
            };
            header.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 72F));
            header.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 28F));

            var left = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                AutoSize = true,
                ColumnCount = 1,
                RowCount = 4,
                Margin = new Padding(0)
            };
            var title = new Label
            {
                Text = "My OpenVPN PC",
                Font = new Font("Segoe UI", 20F, FontStyle.Bold),
                ForeColor = TextColor,
                AutoSize = true,
                Margin = new Padding(0)
            };
            left.Controls.Add(title, 0, 0);
            var subtitle = new Label
            {
                Text = "OpenVPN 3 и AmneziaWG 3.1 · только выбранные приложения идут через VPN",
                ForeColor = Muted,
                AutoSize = true,
                Margin = new Padding(2, 2, 0, 0)
            };
            left.Controls.Add(subtitle, 0, 1);
            _status = new Label
            {
                Text = "Отключено",
                ForeColor = Muted,
                Font = new Font("Segoe UI", 11F, FontStyle.Bold),
                AutoSize = true,
                Margin = new Padding(2, 6, 0, 0)
            };
            left.Controls.Add(_status, 0, 2);
            _connectBtn = new Button
            {
                Text = "Подключить",
                BackColor = Primary,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI", 11F, FontStyle.Bold),
                Size = new Size(220, 44),
                Margin = new Padding(0, 8, 0, 0),
                Anchor = AnchorStyles.Left
            };
            _connectBtn.FlatAppearance.BorderSize = 0;
            _connectBtn.Click += async (s, e) => await ToggleConnect();
            left.Controls.Add(_connectBtn, 0, 3);
            header.Controls.Add(left, 0, 0);

            var right = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill,
                FlowDirection = FlowDirection.RightToLeft,
                WrapContents = false,
                AutoSize = true,
                Margin = new Padding(0),
                Padding = new Padding(0, 6, 0, 0)
            };
            var syncBtn = new Button
            {
                Text = "Синхронизация",
                BackColor = Card,
                ForeColor = TextColor,
                FlatStyle = FlatStyle.Flat,
                Size = new Size(170, 36)
            };
            syncBtn.FlatAppearance.BorderColor = Color.FromArgb(0x2A, 0x36, 0x46);
            syncBtn.Click += (s, e) =>
            {
                using var form = new SyncForm(_profiles);
                form.ShowDialog(this);
                RefreshProfiles();
                UpdateStatus();
            };
            right.Controls.Add(syncBtn);
            header.Controls.Add(right, 1, 0);
            root.Controls.Add(header, 0, 0);

            // Middle: two lists
            var middle = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                ColumnCount = 2,
                RowCount = 1,
                Margin = new Padding(0, 8, 0, 0)
            };
            middle.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50F));
            middle.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50F));
            middle.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));

            _profilesView = new ListView
            {
                View = View.Details,
                FullRowSelect = true,
                HideSelection = false,
                MultiSelect = false,
                BackColor = Card,
                ForeColor = TextColor,
                BorderStyle = BorderStyle.FixedSingle,
                Dock = DockStyle.Fill,
                Margin = new Padding(0)
            };
            _profilesView.Columns.Add("Название", 260);
            _profilesView.Columns.Add("Движок", 110);

            var profilePanel = MakeListPanel("Профили (активен только один)", _profilesView,
                new[]
                {
                    ("Импорт .ovpn / .conf", (Action)ImportProfile),
                    ("Активировать", ActivateSelected),
                    ("Удалить", DeleteSelected)
                });

            _appsList = new CheckedListBox
            {
                BackColor = Card,
                ForeColor = TextColor,
                BorderStyle = BorderStyle.FixedSingle,
                CheckOnClick = true,
                Dock = DockStyle.Fill,
                Margin = new Padding(0)
            };
            _appsList.ItemCheck += (s, e) =>
            {
                if (_loadingApps) return;
                BeginInvoke(new Action(SaveAppsFromList));
            };
            var appsPanel = MakeListPanel("Приложения через VPN (остальные — напрямую)", _appsList,
                new[]
                {
                    ("Обновить список", (Action)RefreshApps),
                    ("Добавить .exe", AddAppExe)
                });

            middle.Controls.Add(profilePanel, 0, 0);
            middle.Controls.Add(appsPanel, 1, 0);
            root.Controls.Add(middle, 0, 1);

            var logLabel = new Label
            {
                Text = "Журнал",
                ForeColor = TextColor,
                Font = new Font("Segoe UI", 10F, FontStyle.Bold),
                AutoSize = true,
                Margin = new Padding(0, 8, 0, 4)
            };
            root.Controls.Add(logLabel, 0, 2);

            _log = new TextBox
            {
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(0x0F, 0x15, 0x1D),
                ForeColor = Color.FromArgb(0xC5, 0xD0, 0xDD),
                BorderStyle = BorderStyle.FixedSingle,
                Dock = DockStyle.Fill,
                Font = new Font("Consolas", 9F),
                Margin = new Padding(0)
            };
            root.Controls.Add(_log, 0, 3);
        }

        private TableLayoutPanel MakeListPanel(string heading, Control list,
            (string text, Action click)[] buttons)
        {
            var panel = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                ColumnCount = 1,
                RowCount = 3,
                Margin = new Padding(0, 0, 8, 0)
            };
            panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            panel.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));
            panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));

            var label = new Label
            {
                Text = heading,
                ForeColor = TextColor,
                Font = new Font("Segoe UI", 10F, FontStyle.Bold),
                AutoSize = true,
                Margin = new Padding(0, 0, 0, 6)
            };
            panel.Controls.Add(label, 0, 0);
            panel.Controls.Add(list, 0, 1);

            var flow = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill,
                AutoSize = true,
                WrapContents = true,
                Margin = new Padding(0, 8, 0, 0),
                Padding = new Padding(0)
            };
            foreach (var (text, click) in buttons)
            {
                var b = new Button
                {
                    Text = text,
                    BackColor = Color.FromArgb(0x1B, 0x26, 0x33),
                    ForeColor = TextColor,
                    FlatStyle = FlatStyle.Flat,
                    AutoSize = true,
                    MinimumSize = new Size(100, 32),
                    Margin = new Padding(0, 0, 8, 6)
                };
                b.FlatAppearance.BorderColor = Color.FromArgb(0x2A, 0x36, 0x46);
                b.Click += (s, e) => click();
                flow.Controls.Add(b);
            }
            panel.Controls.Add(flow, 0, 2);
            return panel;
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
