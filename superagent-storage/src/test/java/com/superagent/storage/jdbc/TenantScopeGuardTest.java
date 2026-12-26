package com.superagent.storage.jdbc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps the schema company-scoped: every table in the company scripts has a {@code company_id}, and only the
 * platform's own tables live outside them.
 */
class TenantScopeGuardTest {

    /**
     * The platform's own, in {@code platform/V2}, {@code V5} and {@code V7}: no company policy, because the caller
     * has no session. The cluster's nodes and leases ({@code platform/V4}) are the deployment's, not a company's; the
     * OAuth / SSO handshake states ({@code platform/V5}) are read by a callback that arrives signed out and learns its
     * company from the row; the open API tokens ({@code platform/V7}) are found by hash before the company is known.
     */
    private static final Set<String> PLATFORM = Set.of("company", "verification_code", "worker",
            "worker_registration_token", "notification_inbound_token", "cluster_node", "cluster_lease", "oauth_state",
            "api_access_token");

    private static final Pattern DDL = Pattern.compile("CREATE TABLE (\\w+)\\s*\\((.*?)\\n\\);", Pattern.DOTALL);

    @Test
    void everyCompanyTableCarriesItsCompany() throws IOException {
        Set<String> unscoped = new TreeSet<>();
        Set<String> tables = new TreeSet<>();
        for (Path f : scripts("company")) {
            Matcher m = DDL.matcher(Files.readString(f));
            while (m.find()) {
                tables.add(m.group(1));
                if (!m.group(2).contains("company_id")) {
                    unscoped.add(m.group(1));
                }
            }
        }
        assertThat(tables).hasSizeGreaterThan(100);
        assertThat(unscoped).isEmpty();
    }

    @Test
    void onlyThePlatformsOwnTablesLiveOutsideTheCompanyScripts() throws IOException {
        Set<String> platform = new TreeSet<>();
        for (Path f : scripts("platform")) {
            Matcher m = DDL.matcher(Files.readString(f));
            while (m.find()) {
                platform.add(m.group(1));
            }
        }
        assertThat(platform).isEqualTo(new TreeSet<>(PLATFORM));
    }

    private static List<Path> scripts(String set) throws IOException {
        Path dir = Path.of("src/main/resources/db/migration", set);
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.toString().endsWith(".sql")).sorted().toList();
        }
    }
}
