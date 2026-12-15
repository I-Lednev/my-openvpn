using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;

namespace MyOpenVpnPc
{
    public sealed class Profile
    {
        public string Id { get; set; } = Guid.NewGuid().ToString();
        public string Name { get; set; } = "Конфиг";
        public string Type { get; set; } = "ovpn";
        public string Config { get; set; } = "";
        public string RemoteId { get; set; } = "";
    }

    public static class ProfileStore
    {
        public static readonly string DataDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "MyOpenVPN");
        private static readonly string ProfilesPath = Path.Combine(DataDir, "profiles.json");
        private static readonly string AppsPath = Path.Combine(DataDir, "apps.json");

        public static List<Profile> Load()
        {
            try
            {
                if (!File.Exists(ProfilesPath)) return new List<Profile>();
                return JsonSerializer.Deserialize<List<Profile>>(File.ReadAllText(ProfilesPath))
                       ?? new List<Profile>();
            }
            catch
            {
                return new List<Profile>();
            }
        }

        public static void Save(List<Profile> profiles)
        {
            Directory.CreateDirectory(DataDir);
            File.WriteAllText(ProfilesPath, JsonSerializer.Serialize(profiles,
                new JsonSerializerOptions { WriteIndented = true }));
        }

        public static string DetectType(string config)
        {
            string s = (config ?? "").ToLowerInvariant();
            return s.Contains("[interface]") && s.Contains("[peer]") ? "awg" : "ovpn";
        }

        public static Profile Add(List<Profile> profiles, string name, string config)
        {
            string unique = name;
            int n = 2;
            while (profiles.Any(p => string.Equals(p.Name, unique, StringComparison.OrdinalIgnoreCase)))
            {
                unique = name + " (" + n + ")";
                n++;
            }
            var p = new Profile
            {
                Name = unique,
                Type = DetectType(config),
                Config = config
            };
            profiles.Add(p);
            Save(profiles);
            return p;
        }

        public static void Delete(List<Profile> profiles, string id)
        {
            profiles.RemoveAll(p => p.Id == id);
            Save(profiles);
        }

        public static void SetRemoteId(List<Profile> profiles, string id, string remoteId)
        {
            var p = profiles.FirstOrDefault(x => x.Id == id);
            if (p != null)
            {
                p.RemoteId = remoteId ?? "";
                Save(profiles);
            }
        }

        public static Profile UpsertFromRemote(List<Profile> profiles, string remoteId,
            string name, string type, string config)
        {
            var existing = profiles.FirstOrDefault(p => p.RemoteId == remoteId);
            if (existing != null)
            {
                bool taken = profiles.Any(o => o.Id != existing.Id &&
                    string.Equals(o.Name, name, StringComparison.OrdinalIgnoreCase));
                if (!taken) existing.Name = name;
                existing.Type = string.IsNullOrEmpty(type) ? DetectType(config) : type;
                existing.Config = config;
                Save(profiles);
                return existing;
            }
            var added = new Profile
            {
                Name = UniqueName(profiles, string.IsNullOrEmpty(name) ? "Конфиг" : name),
                Type = string.IsNullOrEmpty(type) ? DetectType(config) : type,
                Config = config,
                RemoteId = remoteId ?? ""
            };
            profiles.Add(added);
            Save(profiles);
            return added;
        }

        private static string UniqueName(List<Profile> profiles, string name)
        {
            string unique = name;
            int n = 2;
            while (profiles.Any(p => string.Equals(p.Name, unique, StringComparison.OrdinalIgnoreCase)))
            {
                unique = name + " (" + n + ")";
                n++;
            }
            return unique;
        }

        public static List<string> LoadApps()
        {
            try
            {
                if (!File.Exists(AppsPath))
                    return new List<string> { "OpenCode.exe", "opencode-cli.exe" };
                var list = JsonSerializer.Deserialize<List<string>>(File.ReadAllText(AppsPath));
                return list ?? new List<string>();
            }
            catch
            {
                return new List<string> { "OpenCode.exe", "opencode-cli.exe" };
            }
        }

        public static void SaveApps(List<string> apps)
        {
            Directory.CreateDirectory(DataDir);
            File.WriteAllText(AppsPath, JsonSerializer.Serialize(apps,
                new JsonSerializerOptions { WriteIndented = true }));
        }
    }
}
