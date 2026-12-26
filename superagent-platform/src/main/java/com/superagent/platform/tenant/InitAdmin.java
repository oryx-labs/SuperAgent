package com.superagent.platform.tenant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Makes the configured initial administrator on start (superagent.init.admin-username / admin-password), so a fresh
 * install can sign in at once. Only when the account doesn't exist yet: a changed password is never reset. Configured
 * in application.yml only; read at start.
 */
@Component
public class InitAdmin implements ApplicationRunner {

    private final OrganizationService organizations;
    private final String username;
    private final String password;

    public InitAdmin(OrganizationService organizations,
                     @Value("${superagent.init.admin-username:oryxwork}") String username,
                     @Value("${superagent.init.admin-password:oryxwork}") String password) {
        this.organizations = organizations;
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        organizations.ensureInitAdmin(username, password);
    }
}
