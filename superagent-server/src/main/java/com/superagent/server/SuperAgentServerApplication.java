package com.superagent.server;

import com.superagent.cluster.NodeRole;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;

import java.util.ArrayList;
import java.util.List;

/**
 * Deployable server entry point.
 *
 * <p>This module owns the process-level concerns (bootstrap, port, logging).
 * HTTP endpoints and their configuration live in {@code superagent-web}.
 *
 * <p>The node's role ({@code router}, {@code worker}, {@code router+worker}; docs/prd/superagent-cluster.html) comes
 * from {@code --role=…}, {@code SUPERAGENT_ROLE} or {@code superagent.node.role}, default {@code router+worker}. A
 * router-only node doesn't start the embedded Worker; a worker-only node is the Worker program
 * ({@code superagent-worker.jar}), not this server.
 */
@SpringBootApplication
@ComponentScan(basePackages = "com.superagent")
public class SuperAgentServerApplication {

    public static void main(String[] args) {
        List<String> passed = new ArrayList<>();
        String role = null;
        for (String arg : args) {
            if (arg.startsWith("--role=")) {
                role = arg.substring("--role=".length());
                passed.add("--superagent.node.role=" + role);
            } else {
                if (arg.startsWith("--superagent.node.role=")) {
                    role = arg.substring("--superagent.node.role=".length());
                }
                passed.add(arg);
            }
        }
        if (role == null) {
            role = System.getenv("SUPERAGENT_ROLE");
        }
        NodeRole nodeRole = NodeRole.parse(role);
        if (!nodeRole.router()) {
            System.err.println("This node's role is worker only: start the Worker program (superagent-worker.jar) "
                    + "instead of the server.");
            System.exit(2);
        }
        SpringApplication app = new SpringApplication(SuperAgentServerApplication.class);
        if (!nodeRole.worker() && passed.stream().noneMatch(a -> a.startsWith("--superagent.worker.embedded="))) {
            app.setDefaultProperties(java.util.Map.of("superagent.worker.embedded", "false"));
        }
        app.run(passed.toArray(String[]::new));
    }
}
