package com.interface21.jdbc.core;

import com.interface21.dao.DataAccessException;
import com.interface21.jdbc.CannotGetJdbcConnectionException;
import com.interface21.jdbc.datasource.DataSourceUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class JdbcTemplate {

    private static final Logger log = LoggerFactory.getLogger(JdbcTemplate.class);

    private final DataSource dataSource;

    public JdbcTemplate(final DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public int update(final String sql, final Object... args) {
        return update(sql, createPreparedStatementSetter(args));
    }

    public int update(final String sql, final PreparedStatementSetter setter) {
        return execute(sql, setter, PreparedStatement::executeUpdate);
    }

    public <T> List<T> query(final String sql, final RowMapper<T> rowMapper, final Object... args) {
        return query(sql, createPreparedStatementSetter(args), rowMapper);
    }

    public <T> List<T> query(final String sql, final PreparedStatementSetter setter, final RowMapper<T> rowMapper) {
        return execute(sql, setter, pstmt -> mapRows(pstmt, rowMapper));
    }

    public <T> T queryForObject(final String sql, final RowMapper<T> rowMapper, final Object... args) {
        return queryForObject(sql, createPreparedStatementSetter(args), rowMapper);
    }

    public <T> T queryForObject(final String sql, final PreparedStatementSetter setter, final RowMapper<T> rowMapper) {
        return singleResult(sql, query(sql, setter, rowMapper));
    }

    private <T> T singleResult(final String sql, final List<T> results) {
        if (results.isEmpty()) {
            throw new DataAccessException("조회 결과가 없습니다. sql : " + sql);
        }
        if (results.size() > 1) {
            throw new DataAccessException("조회 결과가 1건이 아닙니다. size : " + results.size() + ", sql : " + sql);
        }
        return results.getFirst();
    }

    private <T> T execute(final String sql, final PreparedStatementSetter setter, final PreparedStatementCallback<T> action) {
        log.debug("query : {}", sql);

        try {
            final Connection connection = DataSourceUtils.getConnection(dataSource);
            Throwable failure = null;
            try (final PreparedStatement pstmt = connection.prepareStatement(sql)) {
                setter.setValues(pstmt);
                return action.doInPreparedStatement(pstmt);
            } catch (SQLException | RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                releaseConnection(connection, failure);
            }
        } catch (SQLException e) {
            throw new DataAccessException("SQL 실행 중 오류가 발생했습니다. sql : " + sql, e);
        } catch (CannotGetJdbcConnectionException e) {
            throw new DataAccessException("SQL 실행 중 오류가 발생했습니다. sql : " + sql, e.getCause());
        }
    }

    private void releaseConnection(final Connection connection, final Throwable failure) {
        try {
            DataSourceUtils.releaseConnection(connection, dataSource);
        } catch (RuntimeException e) {
            if (failure == null) {
                throw e;
            }
            if (failure != e) {
                failure.addSuppressed(e);
            }
        }
    }

    private <T> List<T> mapRows(final PreparedStatement pstmt, final RowMapper<T> rowMapper) throws SQLException {
        try (final ResultSet rs = pstmt.executeQuery()) {
            final List<T> results = new ArrayList<>();
            while (rs.next()) {
                results.add(rowMapper.mapRow(rs));
            }
            return results;
        }
    }

    private PreparedStatementSetter createPreparedStatementSetter(final Object... args) {
        return pstmt -> {
            for (int i = 0; i < args.length; i++) {
                pstmt.setObject(i + 1, args[i]);
            }
        };
    }

    @FunctionalInterface
    private interface PreparedStatementCallback<T> {

        T doInPreparedStatement(final PreparedStatement pstmt) throws SQLException;
    }
}
