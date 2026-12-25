package com.superagent.runtime.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The run's view made with Kubernetes: one pod per run on this Worker's node, its RuntimeClass picking the isolation
 * (gVisor's runsc or Kata's microVM; none: Docker's shared kernel). The Worker talks to the cluster with kubectl.
 *
 * <p>What a run sees are the same mounts {@link DockerSandbox} binds, as hostPath volumes of this machine — the
 * workspace among them — so the pod is pinned to the Worker's node ({@code nodeName}; {@code SUPERAGENT_K8S_NODE}
 * overrides the host name it takes by default) and pods never run on another node. The pod's main container only
 * waits ({@link RunWait}); the run starts in it through {@code kubectl exec}, its working directory, command and
 * environment going through the slot's run spec ({@link RunEntry}/{@link RunSpec}), never the command line. stdin,
 * stdout, stderr and the exit code of the exec are the run's; deleting the pod ends it.
 *
 * <p>Pod names are {@code superagent-run-<uuid>}, labelled with {@code org.superagent.sandbox.owner} (a hash of the
 * Worker's data directory) so a restart removes what the last start left; the full path goes in an annotation.
 */
final class K8sSandbox implements Sandbox {

    private static final Logger log = LoggerFactory.getLogger(K8sSandbox.class);

    static final String INSIDE = DockerSandbox.INSIDE;
    static final String SLOT = DockerSandbox.SLOT;
    static final String OWNER = DockerSandbox.OWNER;
    static final String MANAGED = "app.kubernetes.io/managed-by";
    /** The RuntimeClass Picking gVisor (runsc) or Kata: its name decides the isolation level reported. */
    static final String ENV_RUNTIME_CLASS = "SUPERAGENT_K8S_RUNTIME_CLASS";
    static final String ENV_IMAGE = "SUPERAGENT_K8S_IMAGE";
    static final String ENV_NAMESPACE = "SUPERAGENT_K8S_NAMESPACE";
    static final String ENV_NODE = "SUPERAGENT_K8S_NODE";
    static final String DEFAULT_IMAGE = DockerSandbox.IMAGE;
    /** Default-deny egress for every run pod of this install: the relay's Unix socket is the only way out. */
    static final String NETWORK_POLICY = "superagent-run-deny-egress";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final DockerSandbox.Limits limits = DockerSandbox.Limits.of(System.getenv());
    private final String kubectl;
    private final Path dir; // <data-dir>/sandbox: classes, bridge socket
    private final Path slotsDir; // <data-dir>/k8s: per-run slot directories holding the run specs
    private final String owner;
    private final String ownerHash;
    private final String user;
    private final Map<String, String> client; // what kubectl itself needs: KUBECONFIG, its context
    private final String namespace;
    private final String node;
    private final String runtimeClass;
    private final String image;
    private final String isolation;
    private volatile Egress egress;
    private PortBridge bridge;

    K8sSandbox(String kubectl, Path dataDir, String user, Map<String, String> client, String namespace, String node,
               String runtimeClass, String image) {
        this.kubectl = kubectl;
        Path root = dataDir.toAbsolutePath().normalize();
        this.dir = root.resolve("sandbox");
        this.slotsDir = root.resolve("k8s");
        this.owner = root.toString();
        this.ownerHash = hash(owner);
        this.user = user;
        this.client = client;
        this.namespace = blankToNull(namespace);
        this.node = blankToNull(node);
        this.runtimeClass = blankToNull(runtimeClass);
        this.image = blankToNull(image) == null ? DEFAULT_IMAGE : image;
        this.isolation = isolationFor(this.runtimeClass);
    }

    /** kubectl at {@code path}, ready and configured for the cluster. */
    static K8sSandbox start(Path dataDir) {
        String kubectl = DockerSandbox.onPath("kubectl");
        if (kubectl == null) {
            throw new IllegalStateException("--sandbox k8s, but kubectl isn't installed: put it on PATH");
        }
        return start(kubectl, dataDir);
    }

    static K8sSandbox start(String kubectl, Path dataDir) {
        return start(kubectl, dataDir, System.getenv());
    }

    static K8sSandbox start(String kubectl, Path dataDir, Map<String, String> env) {
        if (DockerSandbox.run(List.of(kubectl, "version", "--request-timeout=10s"), null, 30) != 0) {
            throw new IllegalStateException("--sandbox k8s, but kubectl can't reach a Kubernetes cluster: point it at "
                    + "the cluster (KUBECONFIG, or a service account in the pod) and let this Worker's user use it");
        }
        String rc = blankToNull(env.get(ENV_RUNTIME_CLASS));
        if (rc != null && DockerSandbox.run(List.of(kubectl, "get", "runtimeclass", rc), null, 30) != 0) {
            throw new IllegalStateException("--sandbox k8s, but the cluster has no RuntimeClass " + rc + ": register the "
                    + "runtime (" + ("microvm".equals(isolationFor(rc)) ? "Kata" : "gVisor runsc")
                    + ") with a RuntimeClass of that name");
        }
        String node = blankToNull(env.get(ENV_NODE));
        if (node == null) {
            node = hostName();
        }
        K8sSandbox box = new K8sSandbox(kubectl, dataDir, DockerSandbox.user(), DockerSandbox.client(),
                env.get(ENV_NAMESPACE), node, rc, env.get(ENV_IMAGE));
        box.removeLeftovers();
        box.ensureNetworkPolicy();
        return box;
    }

    /**
     * Makes sure run pods can't reach the network (docs/superagent-agent-security.html §5.6): a default-deny egress
     * NetworkPolicy on every pod labelled {@code app.kubernetes.io/managed-by=superagent}. A pod's only way out is
     * the relay's Unix socket (a hostPath file), which no network policy touches, so no egress port is opened. Refuses
     * to start when the policy can't be applied: a K8s run without it would have the node's own network.
     */
    void ensureNetworkPolicy() {
        String policy = networkPolicy();
        if (DockerSandbox.run(kubectl("apply", "-f", "-"), policy, 60) != 0) {
            throw new IllegalStateException("--sandbox k8s, but the default-deny egress NetworkPolicy " + NETWORK_POLICY
                    + " couldn't be applied in namespace " + (namespace == null ? "default" : namespace)
                    + ": the Worker's kubectl user needs to manage networkpolicies");
        }
    }

    String networkPolicy() {
        Map<String, Object> selector = Map.of("matchLabels", Map.of(MANAGED, "superagent"));
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("podSelector", selector);
        spec.put("policyTypes", List.of("Egress"));
        spec.put("egress", List.of());
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("name", NETWORK_POLICY);
        meta.put("labels", Map.of(MANAGED, "superagent"));
        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("apiVersion", "networking.k8s.io/v1");
        policy.put("kind", "NetworkPolicy");
        policy.put("metadata", meta);
        policy.put("spec", spec);
        try {
            return JSON.writeValueAsString(policy);
        } catch (Exception e) {
            throw new IllegalStateException("couldn't write the NetworkPolicy manifest", e);
        }
    }

    /** The isolation a RuntimeClass gives a run: gVisor, microVM (Kata) or Docker's shared kernel. */
    static String isolationFor(String runtimeClass) {
        String rc = runtimeClass == null ? "" : runtimeClass.toLowerCase(Locale.ROOT);
        if (rc.contains("kata") || rc.contains("microvm") || rc.contains("firecracker")) {
            return "microvm";
        }
        if (rc.contains("gvisor") || rc.contains("runsc")) {
            return "gvisor";
        }
        return "docker";
    }

    private static String hostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public String isolation() {
        return isolation;
    }

    @Override
    public synchronized void egress(Egress egress) {
        try {
            Path classes = dir.resolve("classes");
            for (Class<?> c : List.of(RunRelay.class, RunEntry.class, RunSpec.class, RunWait.class)) {
                DockerSandbox.copyClass(c, classes);
            }
            if (bridge != null) {
                bridge.close();
            }
            bridge = PortBridge.start(dir.resolve("bridge.sock"), egress.ports());
            this.egress = egress;
        } catch (IOException e) {
            throw new IllegalStateException("--sandbox k8s, but its runs' bridge couldn't open in " + dir
                    + " (a Unix socket path is at most 107 bytes): " + e.getMessage(), e);
        }
    }

    @Override
    public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) {
        Egress e = egress;
        if (e != null) {
            Sandbox.proxyEnv(pb.environment(), e);
        }
        List<String> cmd = List.copyOf(pb.command());
        Map<String, String> env = new LinkedHashMap<>(pb.environment());
        env.put("TMPDIR", "/tmp");
        List<RunView.Mount> mounts = mountsFor(cmd, env, workdir, writable);
        String name = "superagent-run-" + UUID.randomUUID();
        Path slot = slotsDir.resolve("slot-" + UUID.randomUUID());
        try {
            DockerSandbox.writeSpec(slot.resolve("spec"), workdir, cmd, env);
            if (DockerSandbox.run(kubectl("create", "-f", "-"), manifest(name, slot, mounts), 60) != 0) {
                throw new IllegalStateException("couldn't create the run's pod " + name);
            }
            if (DockerSandbox.run(kubectl("wait", "--for=condition=Ready", "pod/" + name, "--timeout=120s"), null,
                    130) != 0) {
                deletePod(name);
                throw new IllegalStateException("the run's pod " + name + " didn't become Ready");
            }
        } catch (IOException | RuntimeException ex) {
            DockerSandbox.deleteTree(slot);
            if (ex instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException("couldn't start the run's pod " + name + ": " + ex.getMessage(), ex);
        }
        pb.command(execCommand(name));
        pb.environment().clear();
        pb.environment().putAll(client);
        return () -> {
            deletePod(name);
            DockerSandbox.deleteTree(slot);
        };
    }

    /** The run's pod manifest (JSON; kubectl takes it on stdin). */
    private String manifest(String name, Path slot, List<RunView.Mount> mounts) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("name", name);
        meta.put("labels", Map.of(OWNER, ownerHash, MANAGED, "superagent"));
        meta.put("annotations", Map.of(OWNER, owner));

        List<Object> volumes = new ArrayList<>();
        List<Object> volumeMounts = new ArrayList<>();
        int i = 0;
        for (RunView.Mount m : mounts) {
            String v = "m" + (i++);
            Map<String, Object> vol = new LinkedHashMap<>();
            vol.put("name", v);
            if (m.isEmpty()) {
                vol.put("emptyDir", Map.of());
            } else {
                vol.put("hostPath", Map.of("path", m.source().toString(), "type", "Directory"));
            }
            volumes.add(vol);
            Map<String, Object> vm = new LinkedHashMap<>();
            vm.put("name", v);
            vm.put("mountPath", m.target().toString());
            if (!m.writable()) {
                vm.put("readOnly", true);
            }
            volumeMounts.add(vm);
        }
        volumes.add(Map.of("name", "slot", "hostPath", Map.of("path", slot.toString(), "type", "Directory")));
        Map<String, Object> slotMount = new LinkedHashMap<>();
        slotMount.put("name", "slot");
        slotMount.put("mountPath", SLOT);
        volumeMounts.add(slotMount);
        volumes.add(Map.of("name", "tmp", "emptyDir",
                Map.of("medium", "Memory", "sizeLimit", limits.tmpMb() + "Mi")));
        volumeMounts.add(Map.of("name", "tmp", "mountPath", "/tmp"));

        Path java = Path.of(System.getProperty("java.home"));
        List<String> waiter = List.of(java.resolve("bin/java").toString(), "-XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=1", "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr",
                "-cp", INSIDE + "/classes", RunWait.class.getName());

        Map<String, Object> container = new LinkedHashMap<>();
        container.put("name", "run");
        container.put("image", image);
        container.put("imagePullPolicy", "IfNotPresent");
        container.put("command", waiter);
        container.put("env", List.of(Map.of("name", "TMPDIR", "value", "/tmp")));
        container.put("securityContext", Map.of("allowPrivilegeEscalation", false, "readOnlyRootFilesystem", true,
                "capabilities", Map.of("drop", List.of("ALL"))));
        Map<String, String> resources = Map.of("cpu", limits.cpus(), "memory", limits.memoryMb() + "Mi");
        container.put("resources", Map.of("limits", resources, "requests", resources));
        container.put("volumeMounts", volumeMounts);
        container.put("terminationMessagePolicy", "FallbackToLogsOnError");

        String uid = user.contains(":") ? user.substring(0, user.indexOf(':')) : user;
        String gid = user.contains(":") ? user.substring(user.indexOf(':') + 1) : uid;
        Map<String, Object> podSecurity = new LinkedHashMap<>();
        podSecurity.put("runAsNonRoot", true);
        podSecurity.put("runAsUser", Long.parseLong(uid));
        podSecurity.put("runAsGroup", Long.parseLong(gid));

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("restartPolicy", "Never");
        spec.put("automountServiceAccountToken", false);
        spec.put("enableServiceLinks", false);
        spec.put("terminationGracePeriodSeconds", 0);
        if (node != null) {
            spec.put("nodeName", node);
        }
        if (runtimeClass != null) {
            spec.put("runtimeClassName", runtimeClass);
        }
        spec.put("securityContext", podSecurity);
        spec.put("containers", List.of(container));
        spec.put("volumes", volumes);

        Map<String, Object> pod = new LinkedHashMap<>();
        pod.put("apiVersion", "v1");
        pod.put("kind", "Pod");
        pod.put("metadata", meta);
        pod.put("spec", spec);
        try {
            return JSON.writeValueAsString(pod);
        } catch (Exception e) {
            throw new IllegalStateException("couldn't write the pod manifest", e);
        }
    }

    private List<String> execCommand(String name) {
        List<String> cmd = new ArrayList<>(kubectl("exec", "-i", name, "--"));
        Path java = Path.of(System.getProperty("java.home"));
        cmd.addAll(List.of(java.resolve("bin/java").toString(), "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1",
                "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr", "-cp", INSIDE + "/classes",
                RunEntry.class.getName(), SLOT, INSIDE + "/bridge.sock", ports()));
        return cmd;
    }

    private String ports() {
        Egress e = egress;
        return e == null ? "" : String.join(",",
                e.ports().stream().sorted().map(String::valueOf).toList());
    }

    /** The mounts a run's pod gets: the run's view plus the Worker's sandbox directory and JVM (the pod's own entry). */
    private List<RunView.Mount> mountsFor(List<String> cmd, Map<String, String> env, Path workdir,
                                          List<String> writable) {
        RunView view = RunView.of(cmd, env, workdir, writable);
        List<RunView.Mount> extra = new ArrayList<>();
        Path java = Path.of(System.getProperty("java.home"));
        extra.add(new RunView.Mount(dir, Path.of(INSIDE), false));
        extra.add(new RunView.Mount(java, java, false));
        return DockerSandbox.mounts(view, extra);
    }

    private List<String> kubectl(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add(kubectl);
        if (namespace != null) {
            cmd.addAll(List.of("-n", namespace));
        }
        cmd.addAll(List.of(args));
        return cmd;
    }

    private void deletePod(String name) {
        DockerSandbox.run(kubectl("delete", "pod", name, "--grace-period=0", "--force", "--wait=false",
                "--ignore-not-found=true"), null, 60);
    }

    /** Pods of this Worker that outlived it, and slots left by them. */
    private void removeLeftovers() {
        try {
            DockerSandbox.run(kubectl("delete", "pods", "-l", OWNER + "=" + ownerHash, "--grace-period=0", "--force",
                    "--wait=false", "--ignore-not-found=true"), null, 60);
        } catch (RuntimeException e) {
            log.warn("couldn't list this Worker's leftover pods: {}", e.getMessage());
        }
        DockerSandbox.deleteTree(slotsDir);
    }

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) {
                hex.append(String.format("%02x", b));
            }
            return hex.substring(0, 40);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
