using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace YutaSetup
{
    /// <summary>The two Discord folders AGENTS.md refers to. They go next to the project's folder.</summary>
    public static class References
    {
        public const string NewerPage = "https://www.apkmirror.com/apk/discord-inc/discord-chat-for-gamers/";

        private const string ApkName = "discord-126021.apk";
        // Where Aliucord's own manager gets it
        private const string ApkUrl = "https://maven.aliucord.com/releases/com/discord/discord/126021/" + ApkName;
        private const string ApkSha256 = "e354d29388d2b85c134c731e2ed0525f5f97fb90691528c432584b9dee7e36f6";
        private const string JadxName = "jadx-1.5.7";
        private const string JadxUrl = "https://github.com/skylot/jadx/releases/download/v1.5.7/" + JadxName + ".zip";

        // Discord 126.21, decompiled

        public static string SourceFolder(string parent)
        {
            return Path.Combine(parent, "discord-jadx");
        }

        public static Check CheckSource(string parent)
        {
            if (parent == null) return new Check(false, "Choose the project's folder first, this goes next to it");
            string folder = SourceFolder(parent);
            return IsSource(folder) ? new Check(true, folder) : new Check(false, "Downloads the APK and JADX, then decompiles it (takes a few minutes)");
        }

        private static bool IsSource(string folder)
        {
            string main = Path.Combine(folder, @"app\src\main");
            return File.Exists(Path.Combine(main, @"java\com\discord\app\AppActivity.java"))
                && Directory.Exists(Path.Combine(main, @"res\layout"));
        }

        public static void MakeSource(string parent, IOutput output)
        {
            string target = SourceFolder(parent);
            if (IsSource(target)) return;
            RefuseExisting(target);
            string apk = GetApk(parent, output);
            string jadx = GetJadx(parent, output);
            string work = target + ".part";
            Steps.DeleteFolder(work);
            output.Log("Decompiling Discord 126.21...");
            Dictionary<string, string> variables = new Dictionary<string, string>();
            variables["JAVA_TOOL_OPTIONS"] = "-XX:ActiveProcessorCount=4";
            // Without the last three options, JADX puts thousands of small lambda classes inside other files, or leaves them out.
            // Its exit code isn't 0 even when all went well, as a few methods can never be decompiled
            Steps.RunBatch(jadx, " -j 4 --export-gradle --no-move-inner-classes --no-inline-anonymous --no-inline-kotlin-lambda -d " + Steps.Quote(work) + " " + Steps.Quote(apk), parent, null, variables, output);
            if (!IsSource(work)) throw new StepException("JADX didn't decompile Discord. The reason is in the log.");
            Directory.Move(work, target);
            output.Log("Made " + target);
        }

        private static string GetApk(string parent, IOutput output)
        {
            string apk = Path.Combine(parent, ApkName);
            if (File.Exists(apk))
            {
                if (Sha256(apk) != ApkSha256) throw new StepException(apk + " isn't Discord's original APK. Move it away, then try again.");
                return apk;
            }
            string part = apk + ".part";
            output.Log("Downloading " + ApkUrl);
            Steps.Download(ApkUrl, part, output);
            if (Sha256(part) != ApkSha256)
            {
                File.Delete(part);
                throw new StepException("The downloaded APK isn't Discord's original one, so it was deleted.");
            }
            File.Move(part, apk);
            return apk;
        }

        private static string GetJadx(string parent, IOutput output)
        {
            string folder = Path.Combine(parent, JadxName);
            string program = Path.Combine(folder, @"bin\jadx.bat");
            if (File.Exists(program)) return program;
            RefuseExisting(folder);
            string zip = folder + ".zip.part", work = folder + ".part";
            output.Log("Downloading " + JadxUrl);
            Steps.Download(JadxUrl, zip, output);
            Steps.DeleteFolder(work);
            ZipFile.ExtractToDirectory(zip, work);
            File.Delete(zip);
            Directory.Move(work, folder);
            return program;
        }

        private static string Sha256(string file)
        {
            using (SHA256 sha = SHA256.Create())
            using (FileStream stream = File.OpenRead(file))
                return BitConverter.ToString(sha.ComputeHash(stream)).Replace("-", "").ToLowerInvariant();
        }

        // A newer Discord, unpacked

        /// <summary>The newest unpacked one, or null.</summary>
        public static string NewerFolder(string parent)
        {
            if (parent == null) return null;
            return Directory.GetDirectories(parent, "discord-apk-*")
                .Where(f => !f.EndsWith(".part") && File.Exists(Path.Combine(f, @"base\AndroidManifest.xml")))
                .OrderByDescending(f => Steps.VersionOf(Path.GetFileName(f).Substring("discord-apk-".Length)))
                .FirstOrDefault();
        }

        public static Check CheckNewer(string parent)
        {
            if (parent == null) return new Check(false, "Choose the project's folder first, this goes next to it");
            string folder = NewerFolder(parent);
            return folder != null ? new Check(true, folder) : new Check(false, "Needs an .apkm from APKMirror, or a .zip of the folder from your old PC");
        }

        /// <param name="file">An .apkm (a zip of APKs), or a zip of an already unpacked discord-apk folder.</param>
        public static void UnpackNewer(string file, string parent, IOutput output)
        {
            using (ZipArchive archive = ZipFile.OpenRead(file))
            {
                bool bundle = archive.GetEntry("base.apk") != null;
                string name = bundle ? "discord-apk-" + BundleVersion(archive, file) : FolderIn(archive);
                string target = Path.Combine(parent, name), work = target + ".part";
                RefuseExisting(target);
                Steps.DeleteFolder(work);
                output.Log("Unpacking " + file + "...");
                if (bundle)
                {
                    foreach (ZipArchiveEntry apk in archive.Entries.Where(e => IsWanted(e.FullName)))
                    {
                        output.Log(apk.FullName);
                        string copy = work + ".apk";
                        apk.ExtractToFile(copy, true);
                        using (ZipArchive inner = ZipFile.OpenRead(copy))
                            Unpack(inner, "", Path.Combine(work, Path.GetFileNameWithoutExtension(apk.FullName)), output);
                        File.Delete(copy);
                    }
                }
                else Unpack(archive, name + "/", work, output);
                if (!File.Exists(Path.Combine(work, @"base\AndroidManifest.xml"))) throw new StepException("There's no Discord app in that file.");
                Directory.Move(work, target);
                output.Log("Made " + target);
            }
        }

        /// <summary>The app itself and its images for each screen density, not its languages and native libraries.</summary>
        private static bool IsWanted(string name)
        {
            return name == "base.apk" || Regex.IsMatch(name, @"^split_config\.[a-z]+dpi\.apk$");
        }

        private static string BundleVersion(ZipArchive archive, string file)
        {
            string text = Path.GetFileName(file);
            ZipArchiveEntry info = archive.GetEntry("info.json");
            if (info != null)
                using (StreamReader reader = new StreamReader(info.Open())) text = reader.ReadToEnd() + text;
            Match match = Regex.Match(text, "\"release_version\"\\s*:\\s*\"(\\d+\\.\\d+)");
            if (!match.Success) match = Regex.Match(Path.GetFileName(file), @"(\d+\.\d+)");
            if (!match.Success) throw new StepException("Couldn't tell which version of Discord that is. Put it in the file's name, like discord-357.13.apkm.");
            return match.Groups[1].Value;
        }

        private static string FolderIn(ZipArchive archive)
        {
            string first = archive.Entries.Count == 0 ? "" : NameOf(archive.Entries[0]).Split('/')[0];
            if (!Regex.IsMatch(first, @"^discord-apk-[\d.]*\d$"))
                throw new StepException("That's neither an .apkm nor a .zip of a discord-apk folder.");
            return first;
        }

        private static void Unpack(ZipArchive archive, string prefix, string folder, IOutput output)
        {
            string root = Path.GetFullPath(folder) + "\\";
            HashSet<string> used = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            int done = 0;
            foreach (ZipArchiveEntry entry in archive.Entries)
            {
                if (++done % 500 == 0) output.Progress("Unpacking... " + done + " of " + archive.Entries.Count + " files");
                string name = NameOf(entry);
                if (name.EndsWith("/") || !name.StartsWith(prefix)) continue;
                string path = Path.GetFullPath(Path.Combine(root, name.Substring(prefix.Length)));
                if (!path.StartsWith(root, StringComparison.OrdinalIgnoreCase)) throw new StepException("That file has unsafe paths in it: " + name);
                // Android tells a.xml and A.xml apart, Windows doesn't
                string free = path;
                for (int i = 2; !used.Add(free); i++)
                    free = Path.Combine(Path.GetDirectoryName(path), Path.GetFileNameWithoutExtension(path) + "~" + i + Path.GetExtension(path));
                Directory.CreateDirectory(Path.GetDirectoryName(free));
                entry.ExtractToFile(free);
            }
        }

        /// <summary>PowerShell 5.1's zips have \ between folders.</summary>
        private static string NameOf(ZipArchiveEntry entry)
        {
            return entry.FullName.Replace('\\', '/');
        }

        private static void RefuseExisting(string folder)
        {
            if (Directory.Exists(folder)) throw new StepException(folder + " already exists but isn't complete. Move it away, then try again.");
        }
    }
}
