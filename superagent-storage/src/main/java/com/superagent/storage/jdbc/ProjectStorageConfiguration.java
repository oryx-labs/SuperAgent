package com.superagent.storage.jdbc;

import com.superagent.core.file.ProjectFolderStore;
import com.superagent.core.project.ProjectContextStore;
import com.superagent.core.project.ProjectDepartmentStore;
import com.superagent.core.project.ProjectItemStore;
import com.superagent.core.project.ProjectStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC project stores (projects, items, context, shared folders) onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class ProjectStorageConfiguration {

    @Bean
    ProjectStore pgProjectStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectStore(jdbc);
    }

    @Bean
    ProjectItemStore pgProjectItemStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectItemStore(jdbc);
    }

    @Bean
    ProjectContextStore pgProjectContextStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectContextStore(jdbc);
    }

    @Bean
    com.superagent.core.project.ProjectRepoPathStore pgProjectRepoPathStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcProjectRepoPathStore(jdbc);
    }

    @Bean
    ProjectFolderStore pgProjectFolderStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectFolderStore(jdbc);
    }

    @Bean
    ProjectDepartmentStore pgProjectDepartmentStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectDepartmentStore(jdbc);
    }

    @Bean
    com.superagent.core.project.ProjectCommandStore pgProjectCommandStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgProjectCommandStore(jdbc);
    }
}
