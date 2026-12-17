package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;

import javax.sql.DataSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Sets {@code app.company_id} on every connection it hands out, so PostgreSQL's row-level security policies compare
 * their {@code company_id} against the current company. Without a company the setting is cleared first: company tables
 * then return no rows at all, while platform tables (no policy) keep working. The setting is cleared again on close,
 * so a pooled connection never carries one company's scope into another's work.
 */
final class TenantDataSource extends DelegatingDataSource {

    /** Kept as the session's setting; RLS policies read it with {@code current_setting('app.company_id', true)}. */
    static final String COMPANY_SETTING = "app.company_id";

    private final DataSource delegate;

    TenantDataSource(DataSource delegate) {
        this.delegate = delegate;
    }

    @Override
    DataSource delegate() {
        return delegate;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return bind(delegate.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return bind(delegate.getConnection(username, password));
    }

    private Connection bind(Connection connection) throws SQLException {
        setCompany(connection, TenantContext.current().orElse(""));
        return (Connection) Proxy.newProxyInstance(TenantDataSource.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if ("close".equals(method.getName())) {
                        try {
                            setCompany(connection, "");
                        } catch (SQLException ignored) {
                            // an aborted transaction can't take the reset; the next borrow sets it again anyway
                        }
                        connection.close();
                        return null;
                    }
                    try {
                        return method.invoke(connection, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static void setCompany(Connection connection, String companyId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT set_config('" + COMPANY_SETTING + "', ?, false)")) {
            ps.setString(1, companyId);
            ps.execute();
        }
    }

    /** The company the current connection is scoped to, for tests and diagnostics. */
    static Optional<String> companyOf(Connection connection) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT current_setting('" + COMPANY_SETTING + "', true)");
             var rs = ps.executeQuery()) {
            return rs.next() ? Optional.ofNullable(rs.getString(1)).filter(s -> !s.isEmpty()) : Optional.empty();
        }
    }

}
