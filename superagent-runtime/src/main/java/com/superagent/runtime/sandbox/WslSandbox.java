package com.superagent.runtime.sandbox;

import com.superagent.runtime.process.WindowsArgs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The run's view on Windows made with WSL2: the run happens inside a Linux distro in a WSL2 VM, with bubblewrap there
 * making the same view {@link BwrapSandbox} makes on Linux — its own mount and pid namespaces, only the translated
 * workspace (drive paths shown under {@code /mnt/<drive>}), the company's CLI state and the distro's own program
 * directories. It reports isolation {@code bwrap}.
 *
 * <p>The Worker talks to the distro through {@code wsl.exe} ({@code SUPERAGENT_WSL_DISTRO} picks it). The command's
 * program is the same name inside the distro ({@code claude.cmd} on Windows becomes {@code claude} from its PATH);
 * arguments and environment values that are Windows drive paths are translated to {@code /mnt/<drive>/...}. The
 * environment, being what carries the run's keys, never goes on the command line: it is written as a small shell
 * script in a per-run slot directory ({@code <data-dir>/wsl/slot-*}); the command line only names the script, which
 * writes its pid there and execs the run. Stopping goes through the pid held there, since killing the Windows
 * {@code wsl.exe} client alone may leave the Linux process running.
 *
 * <p>WSL2's network is its own: reaching the Worker's services on {@code 127.0.0.1} needs WSL2's mirrored networking
 * (Windows 11 22H2+, {@code networkingMode=mirrored}).
 */
final class WslSandbox implements Sandbox {

    static final String ENV_DISTRO = "SUPERAGENT_WSL_DISTRO";
    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    private static final Pattern KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/].*");
    /** What wsl.exe itself needs from the Windows environment; never the run's own variables (they hold keys). */
    private static final List<String> WINDOWS_KEEP = List.of("SystemRoot", "windir", "PATH", "Path", "USERPROFILE",
            "APPDATA", "LOCALAPPDATA", "TEMP", "TMP", "COMSPEC", "PATHEXT", "ProgramData", "ProgramFiles",
            "ProgramFiles(x86)", "HOMEDRIVE", "HOMEPATH", "USERNAME", "USERDOMAIN");

    private final String wsl;
    private final String distro;
    private final Path slotsDir;
    private volatile Egress egress;

    WslSandbox(String wsl, String distro, Path dataDir) {
        this.wsl = wsl;
        this.distro = blankToNull(distro);
        this.slotsDir = dataDir.toAbsolutePath().normalize().resolve("wsl");
    }

    /** WSL2 with bubblewrap inside it: probed at start, so the run never falls back to no sandbox. */
    static WslSandbox start(Path dataDir) {
        if (!WINDOWS) {
            throw new IllegalStateException("--sandbox wsl, but WSL2 is only on Windows: use bwrap, docker, gvisor or "
                    + "microvm on this machine");
        }
        String wsl = wslExe();
        if (wsl == null) {
            throw new IllegalStateException("--sandbox wsl, but wsl.exe isn't found: install WSL2 (wsl --install) "
                    + "and a Linux distro");
        }
        String distro = blankToNull(System.getenv(ENV_DISTRO));
        WslSandbox box = new WslSandbox(wsl, distro, dataDir);
        List<String> probe = new ArrayList<>(box.wslBase());
        probe.addAll(List.of("--", "bwrap", "--ro-bind", "/", "/", "--unshare-pid", "true"));
        if (DockerSandbox.run(probe, null, 60) != 0) {
            throw new IllegalStateException("--sandbox wsl, but bubblewrap can't run inside WSL2"
                    + (distro == null ? "" : " (" + distro + ")")
                    + ": install bubblewrap in the distro (sudo apt install bubblewrap) and allow unprivileged user "
                    + "namespaces; " + ENV_DISTRO + " picks the distro");
        }
        return box;
    }

    private static String wslExe() {
        String found = DockerSandbox.onPath("wsl.exe");
        if (found != null) {
            return found;
        }
        String root = System.getenv("SystemRoot");
        if (root != null && !root.isBlank()) {
            Path p = Path.of(root, "System32", "wsl.exe");
            if (Files.isRegularFile(p)) {
                return p.toString();
            }
        }
        return null;
    }

    @Override
    public String isolation() {
        return "bwrap";
    }

    @Override
    public void egress(Egress egress) {
        this.egress = egress;
    }

    @Override
    public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) {
        Egress e = egress;
        if (e != null) {
            Sandbox.proxyEnv(pb.environment(), e);
        }
        List<String> cmd = List.copyOf(pb.command());
        Map<String, String> env = new LinkedHashMap<>(pb.environment());
        Path slot = slotsDir.resolve("slot-" + UUID.randomUUID());
        Path script = slot.resolve("run.sh");
        Path stopScript = slot.resolve("stop.sh");
        Path pid = slot.resolve("pid");
        String wWorkdir = wslPath(workdir.toString());
        String wSlot = wslPath(slot);
        try {
            ownerOnlyDir(slot);
            writeOwnerOnly(script, runScript(wSlot, cmd, env));
            writeOwnerOnly(stopScript, STOP_SCRIPT);
            writeOwnerOnly(pid, "");
        } catch (IOException ex) {
            DockerSandbox.deleteTree(slot);
            throw new IllegalStateException("--sandbox wsl, but the run's script couldn't be written in " + slot
                    + ": " + ex.getMessage(), ex);
        }

        List<String> full = new ArrayList<>(wslBase());
        full.addAll(List.of("--", "bwrap", "--die-with-parent", "--new-session",
                "--unshare-pid", "--unshare-ipc", "--unshare-uts", "--unshare-cgroup-try",
                "--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--setenv", "TMPDIR", "/tmp"));
        for (String sys : List.of("/usr", "/bin", "/sbin", "/lib", "/lib32", "/lib64", "/opt", "/nix",
                "/run/systemd/resolve")) {
            full.addAll(List.of("--ro-bind-try", sys, sys));
        }
        for (String etc : List.of("/etc/resolv.conf", "/etc/hosts", "/etc/nsswitch.conf", "/etc/host.conf",
                "/etc/gai.conf", "/etc/passwd", "/etc/group", "/etc/localtime", "/etc/timezone", "/etc/ssl",
                "/etc/ca-certificates", "/etc/pki", "/etc/ld.so.cache", "/etc/ld.so.conf", "/etc/ld.so.conf.d",
                "/etc/alternatives", "/etc/mime.types", "/etc/gitconfig")) {
            full.addAll(List.of("--ro-bind-try", etc, etc));
        }
        full.addAll(List.of("--bind", wWorkdir, wWorkdir));
        for (String w : writable) {
            if (w != null && !w.isBlank()) {
                String t = wslPath(w);
                full.addAll(List.of("--bind-try", t, t));
            }
        }
        for (String dir : envPaths(env)) {
            full.addAll(List.of("--bind-try", dir, dir));
        }
        full.addAll(List.of("--bind", wSlot, wSlot));
        full.addAll(List.of("--chdir", wWorkdir, "--", "sh", wSlot + "/run.sh"));
        pb.command(WindowsArgs.quote(full));
        Map<String, String> kept = new LinkedHashMap<>();
        for (String k : WINDOWS_KEEP) {
            String v = env.get(k);
            if (v != null) {
                kept.put(k, v);
            }
        }
        pb.environment().clear();
        pb.environment().putAll(kept);
        return () -> {
            stop(stopScript, pid);
            DockerSandbox.deleteTree(slot);
        };
    }

    private List<String> wslBase() {
        List<String> base = new ArrayList<>();
        base.add(wsl);
        if (distro != null) {
            base.addAll(List.of("-d", distro));
        }
        return base;
    }

    private void stop(Path stopScript, Path pid) {
        List<String> cmd = new ArrayList<>(wslBase());
        cmd.addAll(List.of("--", "sh", wslPath(stopScript.toString()), wslPath(pid.toString())));
        DockerSandbox.run(WindowsArgs.quote(cmd), null, 30);
    }

    /**
     * The run's environment and command as a shell script: exported values shell-quoted (keys never on a command
     * line), the pid written where the Worker reads it, then the program (same name inside the distro) exec'ed.
     */
    private static String runScript(String wSlot, List<String> cmd, Map<String, String> env) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : env.entrySet()) {
            String k = e.getKey();
            if (k == null || e.getValue() == null || !KEY.matcher(k).matches() || k.equals("PATH")) {
                continue;
            }
            sb.append("export ").append(k).append('=').append(shellQuote(translate(e.getValue()))).append('\n');
        }
        sb.append("export PATH='/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin'\n");
        sb.append("export PATH=\"$PATH:$HOME/.local/bin:$HOME/.npm-global/bin:$HOME/.claude/local\"\n");
        sb.append("echo $$ > ").append(shellQuote(wSlot + "/pid")).append('\n');
        sb.append("exec");
        for (int i = 0; i < cmd.size(); i++) {
            String a = cmd.get(i);
            sb.append(' ').append(shellQuote(i == 0 ? wslProgram(a) : translate(a)));
        }
        return sb.append('\n').toString();
    }

    /** Killing what the pid names (the shell exec'ed into the run); its process group first, then itself. */
    private static final String STOP_SCRIPT = """
            p=$(cat "$1" 2>/dev/null)
            [ -n "$p" ] && { kill -TERM -"$p" 2>/dev/null || kill -TERM "$p" 2>/dev/null; }
            exit 0
            """;

    /** Windows drive paths in the environment's values, translated: each directory or file also bound into the view. */
    private static Set<String> envPaths(Map<String, String> env) {
        Set<String> out = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : env.entrySet()) {
            String v = e.getValue();
            if (v != null && !"PATH".equals(e.getKey()) && !"Path".equals(e.getKey()) && DRIVE.matcher(v).matches()) {
                out.add(wslPath(v));
            }
        }
        return out;
    }

    private static String translate(String value) {
        return DRIVE.matcher(value).matches() ? wslPath(value) : value;
    }

    /** {@code C:\Users\me\x} as WSL sees it: {@code /mnt/c/Users/me/x}. */
    static String wslPath(Path path) {
        return wslPath(path.toString());
    }

    static String wslPath(String windowsPath) {
        String s = windowsPath.replace('\\', '/');
        if (s.length() >= 2 && s.charAt(1) == ':') {
            String drive = s.substring(0, 1).toLowerCase(Locale.ROOT);
            String rest = s.substring(2);
            if (!rest.startsWith("/")) {
                rest = "/" + rest;
            }
            return "/mnt/" + drive + rest;
        }
        return s;
    }

    /** The program inside the distro: {@code C:\...\claude.cmd} becomes {@code claude}. */
    static String wslProgram(String argv0) {
        String name = argv0.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : List.of(".exe", ".cmd", ".bat")) {
            if (lower.endsWith(ext)) {
                return name.substring(0, name.length() - ext.length());
            }
        }
        return name;
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** The slot directory, owner-only: it holds the run's environment. */
    private static void ownerOnlyDir(Path dir) throws IOException {
        Files.createDirectories(dir);
        restrict(dir, "rwx------");
    }

    /** A slot file created empty and tightened before anything is written into it, so the run's keys never sit in a
     * world-readable file. */
    private static void writeOwnerOnly(Path file, String content) throws IOException {
        Files.createFile(file);
        restrict(file, "rw-------");
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    /** POSIX permissions where there are some; on Windows an ACL naming only this user as owner. */
    private static void restrict(Path p, String posix) {
        try {
            Files.setPosixFilePermissions(p, java.nio.file.attribute.PosixFilePermissions.fromString(posix));
            return;
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows: ACL below
        }
        try {
            java.nio.file.attribute.AclFileAttributeView view =
                    Files.getFileAttributeView(p, java.nio.file.attribute.AclFileAttributeView.class);
            if (view != null) {
                view.setAcl(List.of(java.nio.file.attribute.AclEntry.newBuilder()
                        .setType(java.nio.file.attribute.AclEntryType.ALLOW)
                        .setPrincipal(Files.getOwner(p))
                        .setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission.class))
                        .build()));
            }
        } catch (IOException | RuntimeException ignored) {
            // best effort: the data directory's own permissions stand
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
