using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Net;
using System.Reflection;
using System.Runtime.Versioning;
using System.Threading.Tasks;
using System.Windows.Forms;

[assembly: AssemblyTitle("yutaplugins setup")]
[assembly: AssemblyProduct("yutaplugins setup")]
[assembly: AssemblyVersion("1.0.0.0")]
[assembly: TargetFramework(".NETFramework,Version=v4.8")]

namespace YutaSetup
{
    public static class Program
    {
        [STAThread]
        public static void Main()
        {
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new SetupWindow());
        }
    }

    /// <summary>A row per step: a mark, what it is and how it stands, and its button.</summary>
    public class SetupWindow : Form, IOutput
    {
        private static readonly Color Good = Color.FromArgb(24, 128, 56);
        private static readonly Color Todo = Color.FromArgb(190, 90, 0);

        private readonly TableLayoutPanel rows = new TableLayoutPanel();
        private readonly Row java, sockets, git, sdk, project, gradle, source, newer, wsa, build;
        private readonly Button everything = MakeButton("Set up everything");
        private readonly Button again = MakeButton("Check again");
        private readonly Label status = new Label();
        private readonly ProgressBar bar = new ProgressBar();
        private readonly TextBox log = new TextBox();
        private string projectFolder = Steps.FindProject(AppDomain.CurrentDomain.BaseDirectory);
        private bool busy;

        public SetupWindow()
        {
            Text = "yutaplugins setup";
            Font = new Font("Segoe UI", 9F);
            BackColor = SystemColors.Window;
            AutoScaleDimensions = new SizeF(96F, 96F);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(700, 830);
            MinimumSize = new Size(600, 770);
            StartPosition = FormStartPosition.CenterScreen;

            rows.ColumnCount = 3;
            rows.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            rows.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            rows.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            rows.AutoSize = true;
            rows.Dock = DockStyle.Fill;

            java = AddRow("Java (Temurin JDK 21)", OnJava);
            sockets = AddRow("Java fix for Claude's app", delegate { Start("Adding the Java fix", () => Steps.SetSocketFolder(this)); });
            git = AddRow("Git", delegate { Open(Steps.GitPage); });
            sdk = AddRow("Android SDK", OnSdk);
            project = AddRow("Project folder", OnProject);
            gradle = AddRow("Gradle fix for Aliucord's server", delegate { Start("Adding the Gradle fix", () => Steps.WriteInitScript(this)); });
            source = AddRow("Discord 126.21 source (discord-jadx)", OnSource);
            newer = AddRow("Newer Discord's assets (discord-apk)", OnNewer);
            wsa = AddRow("Windows Subsystem for Android (optional)", delegate { Start("Connecting to WSA", ConnectWsa); });
            build = AddRow("Test build (optional)", delegate { Start("Building Fixes", TestBuild); });
            wsa.Set(null, "For installing built plugins. Needs WSA running, with Developer mode on", "Connect");
            build.Set(null, "Builds Fixes, to see that everything works", "Build");

            everything.Click += OnEverything;
            again.Click += delegate { Recheck(); };
            FlowLayoutPanel buttons = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, Margin = new Padding(0, 10, 0, 6) };
            buttons.Controls.Add(everything);
            buttons.Controls.Add(again);

            status.AutoSize = true;
            status.AutoEllipsis = true;
            status.Margin = new Padding(3, 4, 3, 4);
            bar.Dock = DockStyle.Fill;
            bar.Height = 6;
            bar.MarqueeAnimationSpeed = 30;
            log.Multiline = true;
            log.ReadOnly = true;
            log.ScrollBars = ScrollBars.Vertical;
            log.BackColor = SystemColors.Control;
            log.Font = new Font("Consolas", 9F);
            log.Dock = DockStyle.Fill;
            log.AccessibleName = "Log";

            TableLayoutPanel page = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(16), ColumnCount = 1 };
            page.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            foreach (Control part in new Control[] { rows, buttons, status, bar })
            {
                page.RowStyles.Add(new RowStyle(SizeType.AutoSize));
                page.Controls.Add(part);
            }
            page.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            page.Controls.Add(log);
            Controls.Add(page);

            Recheck();
        }

        private static Button MakeButton(string text)
        {
            return new Button { Text = text, AutoSize = true, MinimumSize = new Size(130, 30), UseVisualStyleBackColor = true };
        }

        // The rows

        private class Row
        {
            public readonly Label Mark = new Label { AutoSize = true, Font = new Font("Segoe UI Symbol", 13F), Anchor = AnchorStyles.Left };
            public readonly Label Title = new Label { AutoSize = true, Font = new Font("Segoe UI Semibold", 10F), Margin = new Padding(3, 0, 3, 0) };
            public readonly Label Detail = new Label { AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 1, 3, 0) };
            public readonly Button Button = MakeButton("");

            /// <param name="ok">Null for steps that are run, not checked, and haven't been yet.</param>
            public void Set(bool? ok, string detail, string button)
            {
                Mark.Text = ok == null ? "\u25CB" : ok.Value ? "\u2714" : "\u2757";
                Mark.ForeColor = ok == null ? SystemColors.GrayText : ok.Value ? Good : Todo;
                Mark.AccessibleName = ok == null ? "Not run" : ok.Value ? "Done" : "To do";
                Detail.Text = detail;
                Button.Text = button;
                Button.AccessibleName = Title.Text + ": " + button;
            }
        }

        private Row AddRow(string title, EventHandler onClick)
        {
            Row row = new Row();
            row.Title.Text = title;
            row.Button.Click += onClick;
            row.Button.Anchor = AnchorStyles.Right;
            TableLayoutPanel texts = new TableLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, ColumnCount = 1, Margin = new Padding(3, 6, 3, 6) };
            texts.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            texts.Controls.Add(row.Title);
            texts.Controls.Add(row.Detail);
            int index = rows.RowCount++;
            rows.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            rows.Controls.Add(row.Mark, 0, index);
            rows.Controls.Add(texts, 1, index);
            rows.Controls.Add(row.Button, 2, index);
            return row;
        }

        private void Recheck()
        {
            Check javaNow = Steps.CheckJava(), gitNow = Steps.CheckGit(), sdkNow = Steps.CheckSdk();
            Check projectNow = Steps.CheckProject(projectFolder), gradleNow = Steps.CheckGradle();
            java.Set(javaNow.Ok, javaNow.Detail, !javaNow.Ok && Steps.FindJdk21() != null ? "Set JAVA_HOME" : "Download page");
            Check socketsNow = Steps.CheckSockets();
            sockets.Set(socketsNow.Ok, socketsNow.Detail, socketsNow.Ok ? "Add again" : "Add");
            git.Set(gitNow.Ok, gitNow.Detail, "Download page");
            sdk.Set(sdkNow.Ok, sdkNow.Detail, sdkNow.Ok ? "Set up again" : "Set up");
            project.Set(projectNow.Ok, projectNow.Detail, "Choose folder...");
            gradle.Set(gradleNow.Ok, gradleNow.Detail, gradleNow.Ok ? "Add again" : "Add");
            Check sourceNow = References.CheckSource(ProjectParent()), newerNow = References.CheckNewer(ProjectParent());
            source.Set(sourceNow.Ok, sourceNow.Detail, sourceNow.Ok ? "Open folder" : "Get");
            newer.Set(newerNow.Ok, newerNow.Detail, newerNow.Ok ? "Open folder" : "Get...");
            if (busy) return;
            bool ready = javaNow.Ok && gitNow.Ok && sdkNow.Ok && projectNow.Ok && gradleNow.Ok;
            status.Text = ready ? "Ready to build." + (sourceNow.Ok && newerNow.Ok ? "" : " The Discord folders are only for working on the code.") : "Some steps are left.";
        }

        // The buttons

        private void OnJava(object sender, EventArgs e)
        {
            if (!Steps.CheckJava().Ok && Steps.FindJdk21() != null) Start("Setting JAVA_HOME", () => Steps.SetJavaHome(this));
            else Open(Steps.JdkPage);
        }

        private void OnSdk(object sender, EventArgs e)
        {
            if (AgreeToLicenses()) Start("Setting up the Android SDK", SetUpSdk);
        }

        private void OnProject(object sender, EventArgs e)
        {
            string chosen;
            using (FolderBrowserDialog dialog = new FolderBrowserDialog())
            {
                dialog.Description = "Choose the yutaplugins folder. If you don't have it yet, choose where to put it.";
                if (projectFolder != null) dialog.SelectedPath = projectFolder;
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                chosen = dialog.SelectedPath;
            }
            if (Steps.IsProject(chosen))
            {
                projectFolder = chosen;
                Start("Setting up the project", SetUpProject);
                return;
            }
            DialogResult answer = MessageBox.Show(this, "The repo isn't in that folder. Download it from GitHub to " + chosen + "\\yutaplugins?",
                Text, MessageBoxButtons.YesNo, MessageBoxIcon.Question);
            if (answer != DialogResult.Yes) return;
            Start("Downloading the project", delegate
            {
                projectFolder = Steps.Clone(chosen, this);
                SetUpProject();
            });
        }

        /// <summary>The folder the project is in: Discord's folders go there too.</summary>
        private string ProjectParent()
        {
            return projectFolder == null ? null : System.IO.Path.GetDirectoryName(projectFolder.TrimEnd('\\'));
        }

        private void OnSource(object sender, EventArgs e)
        {
            string parent = ProjectParent();
            if (References.CheckSource(parent).Ok) Open(References.SourceFolder(parent));
            else if (parent == null) Log("Choose the project's folder first.");
            else Start("Getting Discord 126.21's source", () => References.MakeSource(parent, this));
        }

        private void OnNewer(object sender, EventArgs e)
        {
            string parent = ProjectParent(), folder = References.NewerFolder(parent);
            if (folder != null)
            {
                Open(folder);
                return;
            }
            if (parent == null)
            {
                Log("Choose the project's folder first.");
                return;
            }
            DialogResult answer = MessageBox.Show(this, "Do you have the file already? It's an .apkm from APKMirror, or a .zip of the folder from your old PC.\n\n"
                + "No opens APKMirror, where 357.13 or a newer version can be downloaded.", Text, MessageBoxButtons.YesNoCancel, MessageBoxIcon.Question);
            if (answer == DialogResult.No) Open(References.NewerPage);
            if (answer != DialogResult.Yes) return;
            using (OpenFileDialog dialog = new OpenFileDialog())
            {
                dialog.Filter = "Discord (*.apkm, *.zip)|*.apkm;*.zip";
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                string file = dialog.FileName;
                Start("Unpacking Discord", () => References.UnpackNewer(file, parent, this));
            }
        }

        private void OnEverything(object sender, EventArgs e)
        {
            if (!Steps.CheckJava().Ok && Steps.FindJdk21() == null)
            {
                MessageBox.Show(this, "Install Temurin JDK 21 first (the first row's button), then press this again.", Text,
                    MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }
            bool needsSdk = !Steps.CheckSdk().Ok;
            if (needsSdk && !AgreeToLicenses()) return;
            Start("Setting everything up", delegate
            {
                Steps.SetJavaHome(this);
                try
                {
                    Steps.SetSocketFolder(this);
                }
                catch (StepException e2)
                {
                    Log(e2.Message); // the other steps don't need it
                }
                if (needsSdk) SetUpSdk();
                if (projectFolder != null) SetUpProject();
                else Log("No project folder yet: choose it in its row.");
                Steps.WriteInitScript(this);
                if (ProjectParent() != null) References.MakeSource(ProjectParent(), this);
            });
        }

        private bool AgreeToLicenses()
        {
            return MessageBox.Show(this, "This downloads the Android SDK from Google (a few hundred MB) and accepts its licenses for you.\n\n"
                + "The licenses are at developer.android.com/studio/terms. Continue?", Text,
                MessageBoxButtons.OKCancel, MessageBoxIcon.Question) == DialogResult.OK;
        }

        // The work, off the window's thread

        private void SetUpSdk()
        {
            Steps.InstallSdk(this);
            Steps.SetAndroidHome(this);
        }

        private void SetUpProject()
        {
            Steps.WriteLocalProperties(projectFolder, this);
        }

        private void ConnectWsa()
        {
            RunOptional(wsa, () => Steps.ConnectWsa(this), "Connected");
        }

        private void TestBuild()
        {
            RunOptional(build, () => Steps.TestBuild(projectFolder, this), "The build worked");
        }

        private void RunOptional(Row row, Action work, string done)
        {
            string button = row.Button.Text;
            try
            {
                work();
                OnWindow(() => row.Set(true, done, button));
            }
            catch (StepException e)
            {
                OnWindow(() => row.Set(false, e.Message, button));
                throw;
            }
        }

        private async void Start(string what, Action work)
        {
            if (busy) return;
            SetBusy(true);
            status.Text = what + "...";
            Log("");
            Log(what + "...");
            string result = "Done. Restart your terminal and editor, so they see the new settings.";
            try
            {
                await Task.Run(work);
            }
            catch (Exception e)
            {
                // A step's own message is enough; anything else is unexpected, so its details help
                result = "Stopped: " + e.Message;
                if (!(e is StepException)) Log(e.ToString());
            }
            if (IsDisposed) return;
            Log(result);
            Recheck();
            SetBusy(false);
            status.Text = result;
        }

        private void SetBusy(bool now)
        {
            busy = now;
            rows.Enabled = everything.Enabled = again.Enabled = !now;
            bar.Style = now ? ProgressBarStyle.Marquee : ProgressBarStyle.Blocks;
        }

        public void Log(string line)
        {
            OnWindow(() => log.AppendText((log.TextLength == 0 ? "" : Environment.NewLine) + line));
        }

        public void Progress(string line)
        {
            OnWindow(() => status.Text = line);
        }

        private void OnWindow(Action action)
        {
            if (!InvokeRequired)
            {
                if (!IsDisposed) action();
                return;
            }
            try
            {
                BeginInvoke(action);
            }
            catch (InvalidOperationException) { } // the window just closed
        }

        private void Open(string page)
        {
            try
            {
                Process.Start(page);
            }
            catch (System.ComponentModel.Win32Exception)
            {
                Log("Couldn't open " + page);
            }
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (busy && e.CloseReason == CloseReason.UserClosing)
            {
                DialogResult answer = MessageBox.Show(this, "It's still working. Stop it and close?", Text,
                    MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
                if (answer != DialogResult.Yes) e.Cancel = true;
            }
            if (!e.Cancel) Steps.StopRunning();
            base.OnFormClosing(e);
        }
    }
}
