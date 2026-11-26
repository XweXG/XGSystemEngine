using System;
using System.IO;
using System.Windows;
using System.Windows.Threading;

namespace XseShell
{
    public partial class App : Application
    {
        private static readonly string ErrorLog =
            Path.Combine(Path.GetTempPath(), "xse_startup_error.txt");

        protected override void OnStartup(StartupEventArgs e)
        {
            AppDomain.CurrentDomain.UnhandledException += (s, args) =>
                Write(args.ExceptionObject as Exception);

            DispatcherUnhandledException += (s, args) =>
            {
                Write(args.Exception);
                args.Handled = true;
                MessageBox.Show(args.Exception.Message, "XG SYSTEM ENGINE",
                    MessageBoxButton.OK, MessageBoxImage.Error);
                Shutdown(1);
            };

            try
            {
                base.OnStartup(e);
            }
            catch (Exception ex)
            {
                Write(ex);
                throw;
            }
        }

        private static void Write(Exception ex)
        {
            try
            {
                File.AppendAllText(ErrorLog,
                    DateTime.Now.ToString("s") + Environment.NewLine +
                    (ex == null ? "unknown" : ex.ToString()) + Environment.NewLine + Environment.NewLine);
            }
            catch { }
        }
    }
}
