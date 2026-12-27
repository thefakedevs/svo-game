using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Gml.Client.Helpers;
using Gml.Dto.Files;
using Gml.Dto.Profile;
using Gml.Web.Api.Domains.System;

if (args.Length != 1) throw new ArgumentException("Supply the directory containing the two distributed JSON files.");
var data = new Dictionary<string, byte[]>();
foreach (var name in new[] { "cwb.json", "dynamic_fps.json" })
    data[name] = File.ReadAllBytes(Path.Combine(args[0], name));
var cwb = JsonDocument.Parse(data["cwb.json"]).RootElement;
var fps = JsonDocument.Parse(data["dynamic_fps.json"]).RootElement;
if (cwb.GetProperty("windows").GetProperty("borderlessFullscreenType").GetString() != "windows:windowed"
    || cwb.TryGetProperty("fullscreenMode", out _)
    || fps.GetProperty("states").GetProperty("unfocused").GetProperty("frame_rate_target").GetInt32() != 30)
    throw new InvalidDataException("Unexpected defaults");
const string rel = "game data/SVO-Trigger";
const string cache = "svo-assets/fusion-connected-glass-1.0.1.zip";
int tests = 0;
foreach (string folder in new[] { rel + "/config", "config" })
{
    string root = Path.Combine(Path.GetTempPath(), "svo-preferences-" + Guid.NewGuid().ToString("N"));
    var io = new SystemIoProcedures(root, OsType.Windows);
    string FileAt(string name) => Path.Combine(root, rel, "config", name);
    var profile = new ProfileReadInfoDto
    {
        ProfileName = "SVO-Trigger", ReleativePath = rel,
        WhiteListFiles = [], WhiteListFolders = [new ProfileFolderReadDto { Path = folder }],
        Files = data.Select(pair => new ProfileFileReadDto
        {
            Name = pair.Key, Directory = "/" + rel + "/config/" + pair.Key,
            Size = pair.Value.Length, Hash = Convert.ToHexString(SHA1.HashData(pair.Value)).ToLowerInvariant()
        }).ToList()
    };
    async Task Check(string stage, params string[] missing)
    {
        var result = await io.ValidateFilesAsync(profile, root);
        string[] actual = result.ToUpdate.Select(f => f.Name).Order().ToArray();
        if (!actual.SequenceEqual(missing.Order()) || result.ToDelete.Any())
            throw new InvalidDataException($"{stage}: downloads {string.Join(",", actual)}, deletions {result.ToDelete.Length}");
        ++tests;
        foreach (var name in actual)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FileAt(name))!);
            await File.WriteAllBytesAsync(FileAt(name), data[name]);
        }
    }
    try
    {
        await Check("clean", "cwb.json", "dynamic_fps.json");
        await Check("second launch");
        await File.WriteAllTextAsync(FileAt("cwb.json"), """{"windows":{"borderlessFullscreenType":"minecraft:windowed"},"fullscreenMode":"OFF"}""");
        await File.WriteAllTextAsync(FileAt("dynamic_fps.json"), """{"states":{"unfocused":{"frame_rate_target":72}}}""");
        await File.WriteAllTextAsync(FileAt("unrelated.json"), "{}");
        await Check("personal overrides");
        foreach (var item in profile.Files)
        {
            item.Hash = new string('a', 40);
            item.Size = 99;
        }
        await Check("later distribution");
        await File.WriteAllTextAsync(FileAt("dynamic_fps.json"), """{"states":{"unfocused":{"frame_rate_target":1}}}""");
        await Check("explicit 1 fps");
        await File.WriteAllTextAsync(FileAt("dynamic_fps.json"), "{}");
        await Check("built-in defaults saved as empty JSON");
        File.Delete(FileAt("cwb.json"));
        await Check("only CWB missing", "cwb.json");
        if (File.ReadAllText(FileAt("dynamic_fps.json")) != "{}") throw new InvalidDataException();
        File.Delete(FileAt("dynamic_fps.json"));
        await Check("only Dynamic FPS missing", "dynamic_fps.json");
        if (folder.StartsWith(rel))
        {
            var path = Path.Combine(root, rel, cache);
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            await File.WriteAllTextAsync(path, "cache probe, not a zip");
            var before = await io.ValidateFilesAsync(profile, root);
            Console.WriteLine($"Glass cache marked for deletion without an exception: {before.ToDelete.Any(f => f.Name == Path.GetFileName(path))}");
            profile.WhiteListFiles = [new() { Directory = rel + "/" + cache }];
            await Check("only the glass pack is preserved");
        }
    }
    finally
    {
        if (Directory.Exists(root)) Directory.Delete(root, true);
    }
}
Console.WriteLine($"PASS {tests} checks with {typeof(SystemIoProcedures).Assembly.GetName().Name}");
