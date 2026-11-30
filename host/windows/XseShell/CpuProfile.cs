using System;

namespace XseShell
{
    /// <summary>
    /// 老 CPU 运行时降级：不靠猜测型号，直接看核心数与 AVX2 能力。
    /// 代码仍是 x64 基线；老机器只降低并发与刷新频率，不牺牲功能。
    /// </summary>
    public static class CpuProfile
    {
        public static readonly int Cores = Math.Max(1, Environment.ProcessorCount);
        public static readonly bool HasAvx2 = Native.HasAvx2();
        public static readonly bool LowEnd = Cores <= 4 || !HasAvx2;

        public static int ScanSeconds { get { return LowEnd ? 14 : 9; } }

        public static int DecodeThreads
        {
            get
            {
                int byCore = Math.Max(1, Cores / 2);
                return Math.Min(byCore, LowEnd ? 2 : 4);
            }
        }

        public static string Label
        {
            get
            {
                return LowEnd
                    ? "兼容模式 · " + Cores + " 核 · 低并发"
                    : "性能模式 · " + Cores + " 核 · AVX2";
            }
        }
    }
}
