package com.techcourse.service;

import com.interface21.dao.DataAccessException;
import com.interface21.jdbc.CannotGetJdbcConnectionException;
import com.interface21.jdbc.datasource.DataSourceUtils;
import com.interface21.transaction.support.TransactionSynchronizationManager;
import com.techcourse.config.DataSourceConfig;
import com.techcourse.domain.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

public class TxUserService implements UserService {

    private static final Logger log = LoggerFactory.getLogger(TxUserService.class);

    private final DataSource dataSource;
    private final UserService userService;

    public TxUserService(final UserService userService) {
        this(DataSourceConfig.getInstance(), userService);
    }

    public TxUserService(final DataSource dataSource, final UserService userService) {
        this.dataSource = dataSource;
        this.userService = userService;
    }

    @Override
    public User findById(final long id) {
        return userService.findById(id);
    }

    @Override
    public void save(final User user) {
        userService.save(user);
    }

    @Override
    public void changePassword(final long id, final String newPassword, final String createdBy) {
        if (TransactionSynchronizationManager.getResource(dataSource) != null) {
            throw new IllegalStateException("이미 시작된 JDBC 트랜잭션이 있습니다.");
        }
        final Connection connection;
        try {
            connection = DataSourceUtils.getConnection(dataSource);
        } catch (CannotGetJdbcConnectionException e) {
            throw new DataAccessException("비밀번호 변경 트랜잭션 연결을 얻지 못했습니다.", e.getCause());
        }

        Throwable failure = null;
        try {
            TransactionSynchronizationManager.bindResource(dataSource, connection);
            final boolean autoCommit = connection.getAutoCommit();
            if (autoCommit) {
                connection.setAutoCommit(false);
            }
            try {
                userService.changePassword(id, newPassword, createdBy);
                connection.commit();
            } catch (SQLException | RuntimeException | Error e) {
                if (rollback(connection, e) && autoCommit) {
                    restoreAutoCommit(connection, e);
                }
                throw e;
            }
            if (autoCommit) {
                restoreAutoCommit(connection, null);
            }
        } catch (SQLException e) {
            failure = e;
            throw new DataAccessException("비밀번호 변경 트랜잭션 처리에 실패했습니다.", e);
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            TransactionSynchronizationManager.unbindResource(dataSource);
            try {
                DataSourceUtils.releaseConnection(connection, dataSource);
            } catch (RuntimeException e) {
                handleCleanupFailure(failure, e, "비밀번호 변경 커밋 후 JDBC 연결을 닫지 못했습니다.");
            }
        }
    }

    private boolean rollback(final Connection connection, final Throwable failure) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException | RuntimeException e) {
            if (failure != e) {
                failure.addSuppressed(e);
            }
            return false;
        }
    }

    private void restoreAutoCommit(final Connection connection, final Throwable failure) {
        try {
            connection.setAutoCommit(true);
        } catch (SQLException | RuntimeException e) {
            handleCleanupFailure(failure, e, "비밀번호 변경 커밋 후 auto-commit을 복원하지 못했습니다.");
        }
    }

    private void handleCleanupFailure(final Throwable failure, final Exception cleanupFailure, final String message) {
        if (failure == null) {
            log.warn(message, cleanupFailure);
        } else if (failure != cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }
}
