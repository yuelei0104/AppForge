package com.yuelei.appforge.workspace.vue;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;

import java.util.List;

/**
 * Windows Job Object 边界：页面检查的 Chrome 进程树不能在宿主机上无限吃内存或派生进程。
 * 非 Windows 环境退化为无操作；生产目标环境的资源验证以 Windows 为准。
 */
public final class WindowsJob implements AutoCloseable {
    private static final int JOB_OBJECT_EXTENDED_LIMIT_INFORMATION = 9;
    private static final int JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION = 15;
    private static final int KILL_ON_JOB_CLOSE = 0x2000;
    private static final int ACTIVE_PROCESS = 0x8;
    private static final int PROCESS_MEMORY = 0x100;
    private static final int JOB_MEMORY = 0x200;
    private static final int PROCESS_ACCESS = 0x1F0FFF;

    private final Pointer handle;
    private boolean closed;

    private WindowsJob(Pointer handle) {
        this.handle = handle;
    }

    public static WindowsJob limit(Process process, long memoryBytes, int cpuPercent, int processes) {
        if (!Platform.isWindows()) return new WindowsJob(null);
        Kernel32Job api = Native.load("kernel32", Kernel32Job.class);
        Pointer job = api.CreateJobObjectW(null, new WString("appforge-page-check-" + process.pid()));
        if (job == null) throw new IllegalStateException("无法创建页面检查资源作业");
        WindowsJob result = new WindowsJob(job);
        try {
            ExtendedLimit info = new ExtendedLimit();
            info.BasicLimitInformation.LimitFlags =
                    new WinDef.DWORD(
                            KILL_ON_JOB_CLOSE
                                    | ACTIVE_PROCESS
                                    | PROCESS_MEMORY
                                    | JOB_MEMORY);
            info.BasicLimitInformation.ActiveProcessLimit =
                    new WinDef.DWORD(Math.max(1, processes));
            info.ProcessMemoryLimit = new BaseTSD.SIZE_T(memoryBytes);
            info.JobMemoryLimit = new BaseTSD.SIZE_T(memoryBytes);
            info.write();
            if (!api.SetInformationJobObject(
                    job, JOB_OBJECT_EXTENDED_LIMIT_INFORMATION, info.getPointer(), info.size()))
                throw new IllegalStateException(
                        "无法设置页面检查资源限制 size=" + info.size() + " err=" + Native.getLastError());
            CpuRateControl cpu = new CpuRateControl();
            cpu.ControlFlags = new WinDef.DWORD(0x1 | 0x4);
            cpu.CpuRate = new WinDef.DWORD(Math.max(1, Math.min(100, cpuPercent)) * 100L);
            cpu.write();
            if (!api.SetInformationJobObject(
                    job,
                    JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION,
                    cpu.getPointer(),
                    cpu.size()))
                throw new IllegalStateException(
                        "无法设置页面检查 CPU 限制 size=" + cpu.size() + " err=" + Native.getLastError());
            result.assign(api, process.pid());
            for (ProcessHandle child : process.toHandle().descendants().toList()) {
                try {
                    result.assign(api, child.pid());
                } catch (RuntimeException ignored) {
                    // 主进程已进入 Job 后新派生的子进程会自动继承；这里只补已存在的子进程。
                }
            }
            return result;
        } catch (RuntimeException error) {
            result.close();
            throw error;
        }
    }

    private void assign(Kernel32Job api, long pid) {
        Pointer process = api.OpenProcess(PROCESS_ACCESS, false, (int) pid);
        if (process == null) throw new IllegalStateException("无法打开页面检查进程");
        try {
            if (!api.AssignProcessToJobObject(handle, process))
                throw new IllegalStateException("无法将页面检查进程加入资源作业");
        } finally {
            api.CloseHandle(process);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (handle != null) {
            Kernel32Job api = Native.load("kernel32", Kernel32Job.class);
            api.CloseHandle(handle);
        }
    }

    interface Kernel32Job extends Library {
        Pointer CreateJobObjectW(Pointer attributes, WString name);

        boolean SetInformationJobObject(
                Pointer job, int infoClass, Pointer info, int infoLength);

        boolean AssignProcessToJobObject(Pointer job, Pointer process);

        Pointer OpenProcess(int access, boolean inherit, int pid);

        boolean CloseHandle(Pointer handle);
    }

    public static class BasicLimitInformation extends Structure {
        public WinNT.LARGE_INTEGER PerProcessUserTimeLimit;
        public WinNT.LARGE_INTEGER PerJobUserTimeLimit;
        public WinDef.DWORD LimitFlags;
        public BaseTSD.SIZE_T MinimumWorkingSetSize;
        public BaseTSD.SIZE_T MaximumWorkingSetSize;
        public WinDef.DWORD ActiveProcessLimit;
        public BaseTSD.ULONG_PTR Affinity;
        public WinDef.DWORD PriorityClass;
        public WinDef.DWORD SchedulingClass;

        public BasicLimitInformation() {
            PerProcessUserTimeLimit = new WinNT.LARGE_INTEGER(0);
            PerJobUserTimeLimit = new WinNT.LARGE_INTEGER(0);
            LimitFlags = new WinDef.DWORD(0);
            MinimumWorkingSetSize = new BaseTSD.SIZE_T(0);
            MaximumWorkingSetSize = new BaseTSD.SIZE_T(0);
            ActiveProcessLimit = new WinDef.DWORD(0);
            Affinity = new BaseTSD.ULONG_PTR(0);
            PriorityClass = new WinDef.DWORD(0);
            SchedulingClass = new WinDef.DWORD(0);
        }

        @Override
        protected List<String> getFieldOrder() {
            return List.of(
                    "PerProcessUserTimeLimit",
                    "PerJobUserTimeLimit",
                    "LimitFlags",
                    "MinimumWorkingSetSize",
                    "MaximumWorkingSetSize",
                    "ActiveProcessLimit",
                    "Affinity",
                    "PriorityClass",
                    "SchedulingClass");
        }
    }

    public static class ExtendedLimit extends Structure {
        public BasicLimitInformation BasicLimitInformation;
        public WinNT.IO_COUNTERS IoInfo;
        public BaseTSD.SIZE_T ProcessMemoryLimit;
        public BaseTSD.SIZE_T JobMemoryLimit;
        public BaseTSD.SIZE_T PeakProcessMemoryUsed;
        public BaseTSD.SIZE_T PeakJobMemoryUsed;

        public ExtendedLimit() {
            BasicLimitInformation = new BasicLimitInformation();
            IoInfo = new WinNT.IO_COUNTERS();
            ProcessMemoryLimit = new BaseTSD.SIZE_T(0);
            JobMemoryLimit = new BaseTSD.SIZE_T(0);
            PeakProcessMemoryUsed = new BaseTSD.SIZE_T(0);
            PeakJobMemoryUsed = new BaseTSD.SIZE_T(0);
        }

        @Override
        protected List<String> getFieldOrder() {
            return List.of(
                    "BasicLimitInformation",
                    "IoInfo",
                    "ProcessMemoryLimit",
                    "JobMemoryLimit",
                    "PeakProcessMemoryUsed",
                    "PeakJobMemoryUsed");
        }
    }

    public static class CpuRateControl extends Structure {
        public WinDef.DWORD ControlFlags;
        public WinDef.DWORD CpuRate;

        public CpuRateControl() {
            ControlFlags = new WinDef.DWORD(0);
            CpuRate = new WinDef.DWORD(0);
        }

        @Override
        protected List<String> getFieldOrder() {
            return List.of("ControlFlags", "CpuRate");
        }
    }
}
