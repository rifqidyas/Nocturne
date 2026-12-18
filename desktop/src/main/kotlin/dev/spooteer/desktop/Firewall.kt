package dev.spooteer.desktop

import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.WinUser

/**
 * Lets phones on the local network reach Nocturne through the Windows firewall ("Hubungkan HP").
 * Windows asks once by itself, but only for the network type in use at that moment, and
 * "Cancel" there blocks Nocturne for good. Only run when the user clicks the button; Windows
 * then asks for admin permission.
 */
object Firewall {
    enum class Result { ASKED, CANCELLED }

    /** Nocturne.exe; null when started by Gradle (java.exe shouldn't get a rule). Set by tests only. */
    internal var program: String? =
        ProcessHandle.current().info().command().orElse(null)?.takeIf { it.endsWith("\\Nocturne.exe", ignoreCase = true) }

    val available: Boolean get() = program != null

    fun allow(): Result {
        val path = program ?: return Result.CANCELLED
        val code = Shell32.INSTANCE.ShellExecute(null, "runas", "powershell.exe", arguments(path), null, WinUser.SW_HIDE)
        return if (code.toInt() > 32) Result.ASKED else Result.CANCELLED
    }

    /** Takes away the rules that block this program, and allows it from the local network only. */
    internal fun arguments(path: String): String {
        val p = path.replace("'", "''")
        return "-NoProfile -NonInteractive -Command \"" +
            "Get-NetFirewallApplicationFilter -Program '$p' -ErrorAction SilentlyContinue | Get-NetFirewallRule | " +
            "Where-Object { \$_.Direction -eq 'Inbound' -and (\$_.Action -eq 'Block' -or \$_.DisplayName -eq '$RULE') } | Remove-NetFirewallRule; " +
            "New-NetFirewallRule -DisplayName '$RULE' -Direction Inbound -Action Allow -Program '$p' " +
            "-Profile Private,Public -RemoteAddress LocalSubnet\""
    }

    private const val RULE = "Nocturne (Hubungkan HP)"
}
