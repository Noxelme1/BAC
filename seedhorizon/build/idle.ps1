Add-Type 'using System;using System.Runtime.InteropServices;public class I{[StructLayout(LayoutKind.Sequential)]public struct L{public uint s;public uint t;}[DllImport("user32.dll")]public static extern bool GetLastInputInfo(ref L l);public static double S(){var l=new L();l.s=8;GetLastInputInfo(ref l);return ((uint)Environment.TickCount-l.t)/1000.0;}}'
"idle seconds: " + [I]::S()
"games: " + @(Get-Process javaw,RobloxPlayerBeta -ErrorAction SilentlyContinue).Count + ", java: " + @(Get-Process java -ErrorAction SilentlyContinue).Count
"free GB: " + [math]::Round((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory/1MB,1)
