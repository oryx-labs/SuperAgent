package com.superagent.runtime.sandbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a warm container is to run, written by the Worker into the container's slot directory just before it starts and
 * read by {@link RunEntry} (then deleted): its working directory, command line and environment. One line per item,
 * base64 for every value, so a prompt with newlines, tabs or unicode goes through unchanged.
 *
 * <p>Copied into a container as one class file, with {@link RunEntry} and {@link RunRelay}: JDK classes only, no
 * nested classes.
 */
public final class RunSpec {

    public final Path workdir;
    public final List<String> argv;
    public final Map<String, String> env;

    RunSpec(Path workdir, List<String> argv, Map<String, String> env) {
        this.workdir = workdir;
        this.argv = List.copyOf(argv);
        this.env = Map.copyOf(env);
    }

    public static String encode(Path workdir, List<String> argv, Map<String, String> env) {
        StringBuilder sb = new StringBuilder("v1\n");
        Base64.Encoder b64 = Base64.getEncoder();
        if (workdir != null) {
            sb.append("w\t").append(b64.encodeToString(workdir.toString().getBytes(StandardCharsets.UTF_8))).append('\n');
        }
        for (String a : argv) {
            sb.append("a\t").append(b64.encodeToString(a.getBytes(StandardCharsets.UTF_8))).append('\n');
        }
        for (Map.Entry<String, String> e : env.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            sb.append("e\t").append(b64.encodeToString(e.getKey().getBytes(StandardCharsets.UTF_8))).append('\t')
                    .append(b64.encodeToString(e.getValue().getBytes(StandardCharsets.UTF_8))).append('\n');
        }
        return sb.toString();
    }

    public static RunSpec parse(String content) {
        Base64.Decoder b64 = Base64.getDecoder();
        Path workdir = null;
        List<String> argv = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>();
        for (String line : content.split("\n")) {
            if (line.isBlank() || line.equals("v1")) {
                continue;
            }
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "w" -> workdir = Path.of(dec(b64, f[1]));
                case "a" -> argv.add(dec(b64, f[1]));
                case "e" -> {
                    if (f.length >= 3) {
                        env.put(dec(b64, f[1]), dec(b64, f[2]));
                    }
                }
                default -> throw new IllegalArgumentException("unknown run spec line: " + f[0]);
            }
        }
        return new RunSpec(workdir, argv, env);
    }

    private static String dec(Base64.Decoder b64, String s) {
        return new String(b64.decode(s), StandardCharsets.UTF_8);
    }
}
