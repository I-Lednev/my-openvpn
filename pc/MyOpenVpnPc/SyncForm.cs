using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace MyOpenVpnPc
{
    public sealed class SyncForm : Form
    {
        private static readonly Color Bg = Color.FromArgb(0x0B, 0x0F, 0x14);
        private static readonly Color Card = Color.FromArgb(0x14, 0x1C, 0x26);
        private static readonly Color TextColor = Color.FromArgb(0xE7, 0xED, 0xF4);
        private static readonly Color Muted = Color.FromArgb(0x8B, 0x98, 0xA8);
        private static readonly Color Primary = Color.FromArgb(0x4C, 0x9A, 0xFF);
        private static readonly Color Green = Color.FromArgb(0x3D, 0xDC, 0x84);
        private static readonly Color Red = Color.FromArgb(0xFF, 0x5C, 0x5C);
        private const string DefaultServer = "https://chat.l-chat.ru/vpn-sync";
        private static readonly string StatePath = Path.Combine(ProfileStore.DataDir, "sync.json");
        private static readonly HttpClient Http = new HttpClient { Timeout = TimeSpan.FromSeconds(15) };

        private readonly List<Profile> _profiles;
        private sealed class SyncState
        {
            public string Server { get; set; } = DefaultServer;
            public string Username { get; set; } = "Ivan";
            public string Token { get; set; } = "";
            public string ExpiresAt { get; set; } = "";
        }
        private sealed class RemoteConfig
        {
            public string id { get; set; }
            public string name { get; set; }
            public string type { get; set; }
            public string updated_at { get; set; }
            public string content { get; set; }
            public override string ToString() =>
                (type == "awg" ? "AmneziaWG" : "OpenVPN") + " · " + name;
        }
        private sealed class HttpError : Exception
        {
            public int Code { get; }
            public HttpError(int code, string message) : base(message) { Code = code; }
        }

        private SyncState _state = new SyncState();
        private TextBox _server, _user, _pass;
        private Button _loginBtn, _logoutBtn;
        private Label _status;
        private ListBox _local, _remote;
        private Button _uploadBtn, _downloadBtn, _deleteBtn, _refreshBtn;
        private bool _loggedIn;

        public SyncForm(List<Profile> profiles)
        {
            _profiles = profiles;
            Text = "Синхронизация";
            try { Icon = System.Drawing.Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
            AutoScaleMode = AutoScaleMode.Dpi;
            AutoScaleDimensions = new SizeF(96F, 96F);
            AutoScroll = true;
            float scale = 1f;
            try { using var g = CreateGraphics(); scale = g.DpiX / 96f; } catch { }
            if (scale <= 0) scale = 1f;
            var wa = Screen.PrimaryScreen.WorkingArea;
            Width = Math.Max(720, Math.Min(820, (int)(wa.Width / scale) - 24));
            Height = Math.Max(560, Math.Min(640, (int)(wa.Height / scale) - 24));
            BackColor = Bg;
            ForeColor = TextColor;
            Font = new Font("Segoe UI", 9F);
            StartPosition = FormStartPosition.CenterParent;
            LoadState();
            BuildUi();
            RefreshLocal();
            if (!string.IsNullOrEmpty(_state.Token))
            {
                _loggedIn = true;
                ApplyState();
                Shown += async (s, e) => await RefreshRemoteAsync();
            }
            else
            {
                ApplyState();
            }
        }

        private void LoadState()
        {
            try
            {
                if (File.Exists(StatePath))
                    _state = JsonSerializer.Deserialize<SyncState>(File.ReadAllText(StatePath)) ?? new SyncState();
            }
            catch { _state = new SyncState(); }
        }

        private void SaveState()
        {
            try
            {
                Directory.CreateDirectory(ProfileStore.DataDir);
                File.WriteAllText(StatePath, JsonSerializer.Serialize(_state));
            }
            catch { }
        }

        private void BuildUi()
        {
            var title = new Label
            {
                Text = "Синхронизация конфигов",
                Font = new Font("Segoe UI", 16F, FontStyle.Bold),
                ForeColor = TextColor,
                AutoSize = true,
                Location = new Point(20, 14)
            };
            Controls.Add(title);

            var info = new Label
            {
                Text = "Локальные профили работают без входа. Логин нужен только для загрузки и скачивания.",
                ForeColor = Muted,
                AutoSize = true,
                Location = new Point(22, 48)
            };
            Controls.Add(info);

            var loginPanel = new Panel { BackColor = Card, Location = new Point(20, 78), Size = new Size(764, 110) };
            Controls.Add(loginPanel);
            loginPanel.Controls.Add(new Label { Text = "Сервер", ForeColor = Muted, AutoSize = true, Location = new Point(12, 8) });
            _server = new TextBox { Location = new Point(12, 28), Width = 470, Text = _state.Server };
            loginPanel.Controls.Add(_server);
            loginPanel.Controls.Add(new Label { Text = "Логин", ForeColor = Muted, AutoSize = true, Location = new Point(496, 8) });
            _user = new TextBox { Location = new Point(496, 28), Width = 120, Text = string.IsNullOrEmpty(_state.Username) ? "Ivan" : _state.Username };
            loginPanel.Controls.Add(_user);
            loginPanel.Controls.Add(new Label { Text = "Пароль", ForeColor = Muted, AutoSize = true, Location = new Point(12, 56) });
            _pass = new TextBox { Location = new Point(12, 76), Width = 300, UseSystemPasswordChar = true };
            loginPanel.Controls.Add(_pass);
            _loginBtn = MakeButton("Войти", 326, 74, 90, async () => await LoginAsync());
            loginPanel.Controls.Add(_loginBtn);
            _logoutBtn = MakeButton("Выйти", 426, 74, 80, () => Logout());
            loginPanel.Controls.Add(_logoutBtn);

            _status = new Label { ForeColor = Muted, AutoSize = true, Location = new Point(22, 198) };
            Controls.Add(_status);

            Controls.Add(new Label { Text = "Локальные профили", ForeColor = TextColor, Font = new Font("Segoe UI", 10F, FontStyle.Bold), AutoSize = true, Location = new Point(20, 232) });
            _local = new ListBox { Location = new Point(20, 258), Size = new Size(360, 300), BackColor = Card, ForeColor = TextColor, BorderStyle = BorderStyle.FixedSingle };
            Controls.Add(_local);
            _uploadBtn = MakeButton("На сервер", 20, 568, 130, async () => await UploadAsync());
            Controls.Add(_uploadBtn);

            Controls.Add(new Label { Text = "На сервере", ForeColor = TextColor, Font = new Font("Segoe UI", 10F, FontStyle.Bold), AutoSize = true, Location = new Point(420, 232) });
            _remote = new ListBox { Location = new Point(420, 258), Size = new Size(364, 300), BackColor = Card, ForeColor = TextColor, BorderStyle = BorderStyle.FixedSingle };
            Controls.Add(_remote);
            _refreshBtn = MakeButton("Обновить", 420, 568, 100, async () => await RefreshRemoteAsync());
            Controls.Add(_refreshBtn);
            _downloadBtn = MakeButton("Скачать", 528, 568, 100, async () => await DownloadAsync());
            Controls.Add(_downloadBtn);
            _deleteBtn = MakeButton("Удалить", 636, 568, 100, async () => await DeleteAsync());
            Controls.Add(_deleteBtn);
            _deleteBtn.BackColor = Color.FromArgb(0x3A, 0x1C, 0x22);
        }

        private Button MakeButton(string text, int x, int y, int w, Action onClick)
        {
            var b = new Button
            {
                Text = text,
                Location = new Point(x, y),
                Size = new Size(w, 30),
                BackColor = Color.FromArgb(0x1B, 0x26, 0x33),
                ForeColor = TextColor,
                FlatStyle = FlatStyle.Flat
            };
            b.FlatAppearance.BorderColor = Color.FromArgb(0x2A, 0x36, 0x46);
            b.Click += (s, e) => onClick();
            return b;
        }

        private void ApplyState()
        {
            _loginBtn.Visible = !_loggedIn;
            _pass.Visible = !_loggedIn;
            _logoutBtn.Visible = _loggedIn;
            _uploadBtn.Enabled = _loggedIn;
            _refreshBtn.Enabled = _loggedIn;
            _downloadBtn.Enabled = _loggedIn;
            _deleteBtn.Enabled = _loggedIn;
            if (_loggedIn)
                _status.Text = "Вы вошли как " + _state.Username;
            else if (string.IsNullOrEmpty(_status.Text))
                _status.Text = "Вход не выполнен";
        }

        private string Server()
        {
            string s = (_server.Text ?? "").Trim().TrimEnd('/');
            if (!s.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                throw new Exception("Адрес сервера должен начинаться с https://");
            return s;
        }

        private async Task<string> RequestAsync(HttpMethod method, string path, string token, object body = null)
        {
            using var req = new HttpRequestMessage(method, Server() + path);
            if (!string.IsNullOrEmpty(token))
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
            if (body != null)
                req.Content = new StringContent(JsonSerializer.Serialize(body), Encoding.UTF8, "application/json");
            using var resp = await Http.SendAsync(req);
            string text = await resp.Content.ReadAsStringAsync();
            if (!resp.IsSuccessStatusCode)
            {
                string msg = text;
                try { msg = JsonDocument.Parse(text).RootElement.GetProperty("error").GetString(); } catch { }
                throw new HttpError((int)resp.StatusCode, msg);
            }
            return text;
        }

        private string ErrorText(Exception ex)
        {
            if (ex is HttpError he)
            {
                if (he.Code == 401) { _loggedIn = false; _state.Token = ""; SaveState(); ApplyState(); return "Сессия истекла. Войдите снова."; }
                if (he.Code == 409) return "Имя уже занято на сервере.";
                if (he.Code == 413) return "Конфиг слишком большой.";
                if (he.Code == 429) return "Слишком много попыток. Подождите.";
                if (he.Code >= 500) return "Ошибка сервера. Повторите позже.";
                return string.IsNullOrEmpty(he.Message) ? "Ошибка сервера" : he.Message;
            }
            return "Нет связи с сервером: " + ex.Message;
        }

        private async Task LoginAsync()
        {
            try
            {
                string server = Server();
                string user = _user.Text.Trim();
                string pass = _pass.Text;
                if (user.Length == 0 || pass.Length == 0) { _status.Text = "Введите логин и пароль"; return; }
                _status.Text = "Вход…";
                string text = await RequestAsync(HttpMethod.Post, "/api/login", null,
                    new { username = user, password = pass });
                using var doc = JsonDocument.Parse(text);
                _state.Server = server;
                _state.Username = user;
                _state.Token = doc.RootElement.GetProperty("token").GetString();
                _state.ExpiresAt = doc.RootElement.TryGetProperty("expires_at", out var ex) ? ex.GetString() : "";
                SaveState();
                _loggedIn = true;
                _pass.Text = "";
                ApplyState();
                await RefreshRemoteAsync();
            }
            catch (Exception ex)
            {
                _status.Text = ErrorText(ex);
            }
        }

        private void Logout()
        {
            string token = _state.Token;
            _state.Token = "";
            _loggedIn = false;
            SaveState();
            ApplyState();
            _remote.Items.Clear();
            _status.Text = "Вы вышли";
            if (!string.IsNullOrEmpty(token))
                _ = Task.Run(async () =>
                {
                    try { await RequestAsync(HttpMethod.Post, "/api/logout", token, new { }); } catch { }
                });
        }

        private void RefreshLocal()
        {
            _local.Items.Clear();
            foreach (var p in _profiles)
                _local.Items.Add((p.Type == "awg" ? "AmneziaWG" : "OpenVPN") + " · " + p.Name +
                                 (string.IsNullOrEmpty(p.RemoteId) ? "" : "  [на сервере]"));
        }

        private async Task RefreshRemoteAsync()
        {
            if (!_loggedIn) return;
            try
            {
                _status.Text = "Загрузка списка…";
                string text = await RequestAsync(HttpMethod.Get, "/api/configs", _state.Token);
                var list = JsonSerializer.Deserialize<List<RemoteConfig>>(text) ?? new List<RemoteConfig>();
                _remote.Items.Clear();
                foreach (var c in list) _remote.Items.Add(c);
                _status.Text = "Конфигов на сервере: " + list.Count;
            }
            catch (Exception ex)
            {
                _status.Text = ErrorText(ex);
            }
        }

        private async Task UploadAsync()
        {
            int idx = _local.SelectedIndex;
            if (idx < 0 || idx >= _profiles.Count) { _status.Text = "Выберите локальный профиль"; return; }
            var p = _profiles[idx];
            try
            {
                _status.Text = "Загрузка…";
                var body = new { name = p.Name, type = p.Type, content = p.Config };
                string id = p.RemoteId;
                if (!string.IsNullOrEmpty(id))
                {
                    try { await RequestAsync(HttpMethod.Put, "/api/configs/" + id, _state.Token, body); }
                    catch (HttpError he) when (he.Code == 404)
                    {
                        string created = await RequestAsync(HttpMethod.Post, "/api/configs", _state.Token, body);
                        using var doc = JsonDocument.Parse(created);
                        id = doc.RootElement.GetProperty("id").GetString();
                    }
                }
                else
                {
                    string created = await RequestAsync(HttpMethod.Post, "/api/configs", _state.Token, body);
                    using var doc = JsonDocument.Parse(created);
                    id = doc.RootElement.GetProperty("id").GetString();
                }
                p.RemoteId = id;
                ProfileStore.Save(_profiles);
                RefreshLocal();
                await RefreshRemoteAsync();
                _status.Text = "«" + p.Name + "» загружен на сервер";
            }
            catch (Exception ex)
            {
                _status.Text = ErrorText(ex);
            }
        }

        private async Task DownloadAsync()
        {
            if (_remote.SelectedItem is not RemoteConfig c) { _status.Text = "Выберите конфиг на сервере"; return; }
            try
            {
                _status.Text = "Скачивание…";
                string text = await RequestAsync(HttpMethod.Get, "/api/configs/" + c.id, _state.Token);
                var full = JsonSerializer.Deserialize<RemoteConfig>(text);
                ProfileStore.UpsertFromRemote(_profiles, full.id, full.name, full.type, full.content);
                RefreshLocal();
                _status.Text = "«" + full.name + "» добавлен в профили";
            }
            catch (Exception ex)
            {
                _status.Text = ErrorText(ex);
            }
        }

        private async Task DeleteAsync()
        {
            if (_remote.SelectedItem is not RemoteConfig c) { _status.Text = "Выберите конфиг на сервере"; return; }
            if (MessageBox.Show(this, "Удалить «" + c.name + "» с сервера? Локальные профили останутся.",
                    "Синхронизация", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes)
                return;
            try
            {
                await RequestAsync(HttpMethod.Delete, "/api/configs/" + c.id, _state.Token);
                foreach (var p in _profiles.Where(p => p.RemoteId == c.id)) p.RemoteId = "";
                ProfileStore.Save(_profiles);
                RefreshLocal();
                await RefreshRemoteAsync();
                _status.Text = "«" + c.name + "» удалён с сервера";
            }
            catch (HttpError he) when (he.Code == 404)
            {
                foreach (var p in _profiles.Where(p => p.RemoteId == c.id)) p.RemoteId = "";
                ProfileStore.Save(_profiles);
                RefreshLocal();
                await RefreshRemoteAsync();
            }
            catch (Exception ex)
            {
                _status.Text = ErrorText(ex);
            }
        }
    }
}
