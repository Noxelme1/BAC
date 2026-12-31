Add-Type 'using System;using System.Runtime.InteropServices;public class I{[StructLayout(LayoutKind.Sequential)]public struct L{public uint s;public uint t;}[DllImport("user32.dll")]public static extern bool GetLastInputInfo(ref L l);public static double S(){var l=new L();l.s=8;GetLastInputInfo(ref l);return ((uint)Environment.TickCount-l.t)/1000.0;}}'
"idle seconds: " + [I]::S()
# Minecraft, Roblox, whatever runs out of a Steam or Epic library, and programs with a window that have the files of a game beside them.
$g = @(Get-Process | Where-Object { $args0 = $_; $_.Name -in 'javaw','RobloxPlayerBeta','GeometryDash' -or ($_.MainWindowHandle -ne 0 -and $_.Path -and @('steam_api.dll','steam_api64.dll','UnityPlayer.dll','libcocos2d.dll' | Where-Object { Test-Path -LiteralPath (Join-Path (Split-Path $args0.Path) $_) }).Count) -or ($_.Path -and $_.Path -match '\\steamapps\\common\\|\\Epic Games\\(?!Launcher)' -and $_.Path -notmatch 'Wallpaper|Steamworks|Epic Online Services') })
"games: " + $g.Count + ", java: " + @(Get-Process java -ErrorAction SilentlyContinue).Count
"free GB: " + [math]::Round((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory/1MB,1)
