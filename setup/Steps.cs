using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading;
using System.Xml;

namespace YutaSetup
{
    /// <summary>Where a step's messages go. Progress lines replace each other, log lines stay.</summary>
    public interface IOutput
    {
        void Log(string line);
        void Progress(string line);
    }

    public class StepException : Exception
    {
        public StepException(string message) : base(message) { }
    }

    /// <summary>What a row shows.</summary>
    public class Check
    {
        public readonly bool Ok;
        public readonly string Detail;

        public Check(bool ok, string detail)
        {
            Ok = ok;
            Detail = detail;
        }
    }

    /// <summary>The setup itself, without any UI. The checks only read; the other methods change things.</summary>
    public static class Steps
    {
        public const string JdkPage = "https://adoptium.net/temurin/releases/?version=21&os=windows&arch=x64&package=jdk";
        public const string GitPage = "https://git-scm.com/download/win";
        public const string RepoUrl = "https://github.com/yutaplug/yutaplugins.git";
        public const string WsaAddress = "127.0.0.1:58526";

        private const string PackageBase = "https://dl.google.com/android/repository/";
        // Used only when Google's package list can't be read
        private const string KnownTools = PackageBase + "commandlinetools-win-17093898_latest.zip";
        private static readonly string[] Packages = { "platforms;android-36", "build-tools;35.0.0", "platform-tools" };

        // Not constants, so a test can point them somewhere else
        public static string Sdk = Path.Combine(Folder(Environment.SpecialFolder.LocalApplicationData), @"Android\Sdk");
        public static string GradleHome = Path.Combine(Folder(Environment.SpecialFolder.UserProfile), ".gradle");
        public static string SocketFolder = Path.Combine(Folder(Environment.SpecialFolder.UserProfile), ".java-sockets");

        // What Java reads .properties files as
        private static readonly Encoding Latin1 = Encoding.GetEncoding(28591);

        private static Process running;

        private static string SdkManager { get { return Path.Combine(Sdk, @"cmdline-tools\latest\bin\sdkmanager.bat"); } }
        private static string Adb { get { return Path.Combine(Sdk, @"platform-tools\adb.exe"); } }
        private static string InitScript { get { return Path.Combine(GradleHome, @"init.d\aliucord-plugin-marker.gradle.kts"); } }

        // Java

        /// <summary>JAVA_HOME as new programs will see it, not as it was when this one started.</summary>
        private static string JavaHome()
        {
            return SavedVariable("JAVA_HOME");
        }

        public static Check CheckJava()
        {
            string home = JavaHome();
            if (IsJdk21(home)) return new Check(true, "JDK " + JdkVersion(home) + ", JAVA_HOME is set");
            if (FindJdk21() != null) return new Check(false, "Installed, but JAVA_HOME doesn't point to it");
            return new Check(false, "Not installed. Get the .msi, then press Check again");
        }

        public static string FindJdk21()
        {
            string[] parents =
            {
                Path.Combine(Folder(Environment.SpecialFolder.ProgramFiles), "Eclipse Adoptium"),
                Path.Combine(Folder(Environment.SpecialFolder.LocalApplicationData), @"Programs\Eclipse Adoptium")
            };
            return parents.Where(Directory.Exists)
                .SelectMany(p => Directory.GetDirectories(p, "jdk-21*"))
                .Where(IsJdk21)
                .OrderByDescending(p => VersionOf(JdkVersion(p)))
                .FirstOrDefault();
        }

        public static void SetJavaHome(IOutput output)
        {
            if (IsJdk21(JavaHome())) return;
            string jdk = FindJdk21();
            if (jdk == null) throw new StepException("Install Temurin JDK 21 first.");
            Environment.SetEnvironmentVariable("JAVA_HOME", jdk, EnvironmentVariableTarget.User);
            output.Log("JAVA_HOME is now " + jdk);
        }

        // Java's local sockets

        // In programs started by Claude's desktop app, sockets in AppData, where the temp folder is, can't be connected to.
        // Java reads another folder for them from its own settings file, so every program that uses this Java gets it.
        private const string SocketSetting = "jdk.net.unixdomain.tmpdir";

        public static Check CheckSockets()
        {
            string home = JavaHome();
            if (!IsJdk21(home)) return new Check(false, "Do the Java step first");
            return HasSocketFolder(home) ? new Check(true, "Java's sockets are in " + SocketFolder)
                : new Check(false, "Without it, builds started by Claude's app can fail. Needed again after a Java update");
        }

        public static void SetSocketFolder(IOutput output)
        {
            string home = JavaHome();
            if (!IsJdk21(home)) throw new StepException("Do the Java step first.");
            SetSocketFolder(home, output);
        }

        internal static bool HasSocketFolder(string home)
        {
            string file = NetProperties(home);
            return Directory.Exists(SocketFolder) && File.Exists(file)
                && File.ReadAllLines(file, Latin1).LastOrDefault(IsSocketLine) == PropertyLine(SocketSetting, SocketFolder);
        }

        internal static void SetSocketFolder(string home, IOutput output)
        {
            Directory.CreateDirectory(SocketFolder);
            if (HasSocketFolder(home)) return;
            string file = NetProperties(home);
            List<string> lines = File.ReadAllLines(file, Latin1).Where(l => !IsSocketLine(l)).ToList();
            lines.Add(PropertyLine(SocketSetting, SocketFolder));
            try
            {
                File.WriteAllText(file, string.Join("\n", lines) + "\n", Latin1);
            }
            catch (UnauthorizedAccessException)
            {
                throw new StepException("Windows doesn't let Setup change " + file
                    + ". Close Setup, right-click Setup.exe, choose Run as administrator, and press this step's button again.");
            }
            output.Log("Java's sockets are now in " + SocketFolder + ", set in " + file);
        }

        private static string NetProperties(string home)
        {
            return Path.Combine(home, @"conf\net.properties");
        }

        private static bool IsSocketLine(string line)
        {
            return line.TrimStart().StartsWith(SocketSetting);
        }

        private static bool IsJdk21(string home)
        {
            return !string.IsNullOrEmpty(home) && File.Exists(Path.Combine(home, @"bin\javac.exe"))
                && VersionOf(JdkVersion(home)).Major == 21;
        }

        private static string JdkVersion(string home)
        {
            string release = Path.Combine(home, "release");
            if (!File.Exists(release)) return "";
            string line = File.ReadAllLines(release).FirstOrDefault(l => l.StartsWith("JAVA_VERSION="));
            return line == null ? "" : line.Substring("JAVA_VERSION=".Length).Trim('"');
        }

        internal static Version VersionOf(string text)
        {
            Version version;
            return Version.TryParse(text.Contains(".") ? text : text + ".0", out version) ? version : new Version(0, 0);
        }

        // Git

        public static Check CheckGit()
        {
            string git = FindGit();
            return git != null ? new Check(true, git) : new Check(false, "Not installed. Install it, then press Check again");
        }

        private static string FindGit()
        {
            string path = Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.Machine) + ";"
                + Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.User);
            foreach (string folder in path.Split(';'))
            {
                try
                {
                    string git = Path.Combine(Environment.ExpandEnvironmentVariables(folder.Trim().Trim('"')), "git.exe");
                    if (Path.IsPathRooted(git) && File.Exists(git)) return git;
                }
                catch (ArgumentException) { } // a broken PATH entry
            }
            return null;
        }

        // Android SDK

        public static Check CheckSdk()
        {
            List<string> missing = new List<string>();
            if (!File.Exists(SdkManager)) missing.Add("command-line tools");
            missing.AddRange(MissingPackages());
            if (missing.Count > 0) return new Check(false, "Missing: " + string.Join(", ", missing));
            if (!SamePath(SavedVariable("ANDROID_HOME"), Sdk)) return new Check(false, "Installed, but ANDROID_HOME doesn't point to it");
            return new Check(true, Sdk);
        }

        private static List<string> MissingPackages()
        {
            return Packages.Where(p => !File.Exists(Path.Combine(Sdk, p.Replace(';', '\\'), "package.xml"))).ToList();
        }

        public static void InstallSdk(IOutput output)
        {
            if (!IsJdk21(JavaHome())) throw new StepException("The Android SDK's installer needs Java: do the Java step first.");
            if (!File.Exists(SdkManager)) InstallTools(FindToolsUrl(output), output);
            InstallPackages(output);
        }

        public static void SetAndroidHome(IOutput output)
        {
            if (SamePath(SavedVariable("ANDROID_HOME"), Sdk)) return;
            Environment.SetEnvironmentVariable("ANDROID_HOME", Sdk, EnvironmentVariableTarget.User);
            output.Log("ANDROID_HOME is now " + Sdk);
        }

        /// <summary>The newest command-line tools: Google's package list has a zip for each system.</summary>
        public static string FindToolsUrl(IOutput output)
        {
            try
            {
                XmlDocument list = new XmlDocument { XmlResolver = null };
                using (WebClient web = new WebClient()) list.LoadXml(web.DownloadString(PackageBase + "repository2-3.xml").TrimStart('\uFEFF'));
                XmlNode url = list.SelectSingleNode("//*[local-name()='remotePackage'][@path='cmdline-tools;latest']"
                    + "//*[local-name()='archive'][*[local-name()='host-os']='windows']//*[local-name()='url']");
                if (url != null) return PackageBase + url.InnerText.Trim();
                output.Log("Google's package list has no command-line tools for Windows; using a known release.");
            }
            catch (Exception e)
            {
                if (!(e is WebException) && !(e is XmlException)) throw;
                output.Log("Couldn't read Google's package list (" + e.Message + "); using a known release.");
            }
            return KnownTools;
        }

        public static void InstallTools(string url, IOutput output)
        {
            string parent = Path.Combine(Sdk, "cmdline-tools");
            string target = Path.Combine(parent, "latest");
            string work = Path.Combine(parent, ".setup"); // on the same drive as the target, so it can be moved there
            DeleteFolder(work);
            Directory.CreateDirectory(work);
            try
            {
                string zip = Path.Combine(work, "tools.zip");
                output.Log("Downloading " + url);
                Download(url, zip, output);
                output.Progress("Unpacking...");
                ZipFile.ExtractToDirectory(zip, work);
                DeleteFolder(target); // only there when an earlier install was cut off
                Directory.Move(Path.Combine(work, "cmdline-tools"), target);
                output.Log("Command-line tools installed.");
            }
            finally
            {
                DeleteFolder(work);
            }
        }

        internal static void Download(string url, string file, IOutput output)
        {
            using (WebClient web = new WebClient())
            using (ManualResetEvent done = new ManualResetEvent(false))
            {
                AsyncCompletedEventArgs result = null;
                int shown = -1;
                web.DownloadProgressChanged += delegate(object sender, DownloadProgressChangedEventArgs e)
                {
                    if (e.ProgressPercentage == shown) return;
                    shown = e.ProgressPercentage;
                    output.Progress("Downloading... " + shown + "% of " + e.TotalBytesToReceive / 1000000 + " MB");
                };
                web.DownloadFileCompleted += delegate(object sender, AsyncCompletedEventArgs e)
                {
                    result = e;
                    done.Set();
                };
                web.DownloadFileAsync(new Uri(url), file);
                done.WaitOne();
                if (result.Error != null) throw new StepException("The download failed: " + result.Error.Message);
            }
        }

        private static void InstallPackages(IOutput output)
        {
            string root = " --sdk_root=" + Quote(Sdk) + " ";
            string yes = string.Concat(Enumerable.Repeat("y\n", 30));
            output.Log("Accepting the SDK licenses...");
            RunBatch(SdkManager, root + "--licenses", null, yes, null, output);
            output.Log("Installing " + string.Join(", ", Packages) + "...");
            int code = RunBatch(SdkManager, root + string.Join(" ", Packages.Select(Quote)), null, yes, null, output);
            List<string> missing = MissingPackages();
            if (code != 0 || missing.Count > 0)
                throw new StepException("The SDK's installer failed (code " + code + "). Missing: " + string.Join(", ", missing));
        }

        // Project

        public static bool IsProject(string folder)
        {
            return !string.IsNullOrEmpty(folder) && File.Exists(Path.Combine(folder, "gradlew.bat"))
                && File.Exists(Path.Combine(folder, @"plugins\Fixes\build.gradle.kts"));
        }

        /// <summary>The repo this program is in, or null.</summary>
        public static string FindProject(string start)
        {
            for (DirectoryInfo folder = new DirectoryInfo(start.TrimEnd(Path.DirectorySeparatorChar)); folder != null; folder = folder.Parent)
                if (IsProject(folder.FullName)) return folder.FullName;
            return null;
        }

        public static Check CheckProject(string project)
        {
            if (project == null) return new Check(false, "Choose the yutaplugins folder, or where to download it");
            string saved = File.Exists(LocalProperties(project))
                ? File.ReadAllLines(LocalProperties(project)).FirstOrDefault(IsSdkLine) : null;
            return saved == SdkLine() ? new Check(true, project) : new Check(false, "local.properties doesn't name the SDK yet: " + project);
        }

        public static void WriteLocalProperties(string project, IOutput output)
        {
            string file = LocalProperties(project);
            List<string> lines = File.Exists(file) ? File.ReadAllLines(file).Where(l => !IsSdkLine(l)).ToList() : new List<string>();
            lines.Add(SdkLine());
            File.WriteAllLines(file, lines, new UTF8Encoding(false));
            output.Log("Saved the SDK's folder in " + file);
        }

        public static string Clone(string parent, IOutput output)
        {
            string git = FindGit();
            if (git == null) throw new StepException("Install Git first.");
            string target = Path.Combine(parent, "yutaplugins");
            if (Directory.Exists(target) && Directory.EnumerateFileSystemEntries(target).Any())
                throw new StepException(target + " already exists and isn't empty.");
            output.Log("Downloading the repo to " + target + "...");
            int code = Run(git, "clone " + RepoUrl + " " + Quote(target), parent, null, null, 0, output);
            if (code != 0 || !IsProject(target)) throw new StepException("git clone failed (code " + code + ").");
            return target;
        }

        private static string LocalProperties(string project)
        {
            return Path.Combine(project, "local.properties");
        }

        private static bool IsSdkLine(string line)
        {
            return line.TrimStart().StartsWith("sdk.dir");
        }

        private static string SdkLine()
        {
            return PropertyLine("sdk.dir", Sdk);
        }

        /// <summary>A .properties file reads \ and : as special, and anything outside Latin-1 has to be escaped.</summary>
        private static string PropertyLine(string name, string value)
        {
            StringBuilder line = new StringBuilder(name + "=");
            foreach (char c in value)
            {
                if (c == '\\' || c == ':') line.Append('\\').Append(c);
                else if (c > 126) line.Append("\\u").Append(((int)c).ToString("x4"));
                else line.Append(c);
            }
            return line.ToString();
        }

        // Gradle

        // maven.aliucord.com answers missing files with 502 instead of 404, so Gradle's check for the plugin marker's
        // (nonexistent) .jar disables the whole repository. This names the plugin's module, so the marker is never asked for.
        private const string InitScriptText =
            "beforeSettings {\n" +
            "    pluginManagement.resolutionStrategy.eachPlugin {\n" +
            "        if (requested.id.id == \"com.aliucord.plugin\") {\n" +
            "            useModule(\"com.aliucord:gradle:${requested.version}\")\n" +
            "        }\n" +
            "    }\n" +
            "}\n";

        public static Check CheckGradle()
        {
            bool there = File.Exists(InitScript)
                && File.ReadAllText(InitScript).Replace("\r", "").Trim() == InitScriptText.Trim();
            return new Check(there, there ? "Added to " + GradleHome : "Without it, builds can't download Aliucord's Gradle plugin");
        }

        public static void WriteInitScript(IOutput output)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(InitScript));
            File.WriteAllText(InitScript, InitScriptText, new UTF8Encoding(false));
            output.Log("Wrote " + InitScript);
        }

        // WSA

        public static void ConnectWsa(IOutput output)
        {
            if (!File.Exists(Adb)) throw new StepException("adb comes with the Android SDK: do that step first.");
            Collector answer = new Collector(output);
            Run(Adb, "connect " + WsaAddress, null, null, null, 30000, answer);
            // adb's exit code is 0 also when it couldn't connect
            if (!answer.Text.Contains("connected to " + WsaAddress))
                throw new StepException("WSA didn't answer. Start it and turn on Developer mode in its settings.");
        }

        // Test build

        public static void TestBuild(string project, IOutput output)
        {
            if (project == null) throw new StepException("Choose the project's folder first.");
            string home = JavaHome();
            if (!IsJdk21(home)) throw new StepException("Do the Java step first.");
            // 4 threads keep the PC usable
            Dictionary<string, string> variables = new Dictionary<string, string>();
            variables["JAVA_TOOL_OPTIONS"] = "-XX:ActiveProcessorCount=4";
            output.Log("Building Fixes. The first build downloads a lot and can take several minutes...");
            // Nothing stays running in the background afterwards
            int code = RunBatch(Path.Combine(project, "gradlew.bat"),
                " :plugins:Fixes:make --no-daemon --console=plain -Pkotlin.compiler.execution.mode=in-process", project, null, variables, output);
            if (code != 0) throw new StepException("The build failed (code " + code + "). The reason is in the log.");
            output.Log(@"It works: plugins\Fixes\build\outputs\Fixes.zip");
        }

        // Running programs

        /// <summary>Ends the program a step is running, with everything it started.</summary>
        public static void StopRunning()
        {
            Process process = running;
            if (process == null) return;
            try
            {
                if (process.HasExited) return;
                ProcessStartInfo kill = new ProcessStartInfo("taskkill.exe", "/T /F /PID " + process.Id);
                kill.UseShellExecute = false;
                kill.CreateNoWindow = true;
                using (Process killer = Process.Start(kill)) killer.WaitForExit(5000);
            }
            catch (InvalidOperationException) { } // it just ended
        }

        internal static int RunBatch(string file, string arguments, string folder, string input,
            Dictionary<string, string> variables, IOutput output)
        {
            // With /s, cmd removes only the outermost quotes
            return Run("cmd.exe", "/d /s /c \"" + Quote(file) + arguments + "\"", folder, input, variables, 0, output);
        }

        /// <param name="timeout">In milliseconds, or 0 to wait as long as it takes.</param>
        private static int Run(string file, string arguments, string folder, string input,
            Dictionary<string, string> variables, int timeout, IOutput output)
        {
            ProcessStartInfo info = new ProcessStartInfo(file, arguments);
            info.UseShellExecute = false;
            info.CreateNoWindow = true;
            info.RedirectStandardOutput = true;
            info.RedirectStandardError = true;
            info.RedirectStandardInput = true;
            if (folder != null) info.WorkingDirectory = folder;
            // This program may have started before they were set
            string java = JavaHome();
            if (!string.IsNullOrEmpty(java)) info.EnvironmentVariables["JAVA_HOME"] = java.TrimEnd('\\');
            info.EnvironmentVariables["ANDROID_HOME"] = Sdk;
            if (variables != null)
                foreach (KeyValuePair<string, string> variable in variables) info.EnvironmentVariables[variable.Key] = variable.Value;

            using (Process process = new Process { StartInfo = info })
            using (CountdownEvent streams = new CountdownEvent(2))
            {
                bool open = true;
                object gate = new object();
                DataReceivedEventHandler onLine = delegate(object sender, DataReceivedEventArgs e)
                {
                    lock (gate)
                    {
                        if (!open) return;
                        if (e.Data == null) streams.Signal();
                        else ShowLine(e.Data, output);
                    }
                };
                process.OutputDataReceived += onLine;
                process.ErrorDataReceived += onLine;
                process.Start();
                running = process;
                try
                {
                    process.BeginOutputReadLine();
                    process.BeginErrorReadLine();
                    try
                    {
                        if (input != null) process.StandardInput.Write(input);
                        process.StandardInput.Close();
                    }
                    catch (IOException) { } // it ended without reading everything

                    if (!process.WaitForExit(timeout == 0 ? int.MaxValue : timeout))
                    {
                        StopRunning();
                        throw new StepException(Path.GetFileName(file) + " didn't finish in time.");
                    }
                    // Not until the streams end: adb's server keeps running and holds on to them
                    streams.Wait(2000);
                    return process.ExitCode;
                }
                finally
                {
                    running = null;
                    lock (gate) open = false;
                }
            }
        }

        private static void ShowLine(string line, IOutput output)
        {
            string text = line.Trim();
            if (text.Length == 0) return;
            // JADX's progress, and sdkmanager's: "[====     ] 40% Unzipping..."
            if (text.StartsWith("INFO  - progress:")) output.Progress("Decompiling... " + text.Substring("INFO  - progress:".Length).Trim());
            else if (text.StartsWith("[") && text.Contains("%")) output.Progress(text.Substring(text.IndexOf(']') + 1).Trim());
            else output.Log(text);
        }

        private class Collector : IOutput
        {
            private readonly IOutput next;
            private readonly StringBuilder lines = new StringBuilder();

            public Collector(IOutput next) { this.next = next; }

            public string Text { get { lock (lines) return lines.ToString(); } }

            public void Log(string line)
            {
                lock (lines) lines.AppendLine(line);
                next.Log(line);
            }

            public void Progress(string line) { next.Progress(line); }
        }

        // Small helpers

        private static string SavedVariable(string name)
        {
            string user = Environment.GetEnvironmentVariable(name, EnvironmentVariableTarget.User);
            return string.IsNullOrEmpty(user) ? Environment.GetEnvironmentVariable(name, EnvironmentVariableTarget.Machine) : user;
        }

        private static bool SamePath(string a, string b)
        {
            return a != null && string.Equals(a.TrimEnd('\\'), b.TrimEnd('\\'), StringComparison.OrdinalIgnoreCase);
        }

        internal static string Quote(string text)
        {
            return "\"" + text + "\"";
        }

        private static string Folder(Environment.SpecialFolder folder)
        {
            return Environment.GetFolderPath(folder);
        }

        internal static void DeleteFolder(string folder)
        {
            if (Directory.Exists(folder)) Directory.Delete(folder, true);
        }
    }
}
