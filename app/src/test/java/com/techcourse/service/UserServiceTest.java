package com.techcourse.service;

import com.techcourse.config.DataSourceConfig;
import com.techcourse.dao.UserDao;
import com.techcourse.dao.UserHistoryDao;
import com.techcourse.domain.User;
import com.techcourse.support.jdbc.init.DatabasePopulatorUtils;
import com.interface21.dao.DataAccessException;
import com.interface21.jdbc.core.JdbcTemplate;
import com.interface21.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private UserDao userDao;

    @BeforeEach
    void setUp() {
        this.dataSource = DataSourceConfig.getInstance();
        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.userDao = new UserDao(jdbcTemplate);

        DatabasePopulatorUtils.execute(dataSource);
        jdbcTemplate.update("truncate table user_history restart identity");
        jdbcTemplate.update("truncate table users restart identity");
        final var user = new User("gugu", "password", "hkkang@woowahan.com");
        userDao.insert(user);
    }

    @Test
    void testChangePassword() {
        final var userHistoryDao = new UserHistoryDao(jdbcTemplate);
        final var appUserService = new AppUserService(userDao, userHistoryDao);
        final var userService = new TxUserService(appUserService);

        final var newPassword = "qqqqq";
        final var createBy = "gugu";
        userService.changePassword(1L, newPassword, createBy);

        final var actual = userService.findById(1L);

        assertThat(actual.getPassword()).isEqualTo(newPassword);
        final var historyCount = jdbcTemplate.queryForObject(
                "select count(*) from user_history where user_id = ? and password = ? and created_by = ? and created_at is not null",
                rs -> rs.getLong(1), 1L, newPassword, createBy);
        assertThat(historyCount).isEqualTo(1L);
        assertThat(TransactionSynchronizationManager.getResource(dataSource)).isNull();
    }

    @Test
    void testTransactionRollback() {
        // 트랜잭션 롤백 테스트를 위해 mock으로 교체
        final var userHistoryDao = new MockUserHistoryDao(jdbcTemplate);
        final var appUserService = new AppUserService(userDao, userHistoryDao);
        final var userService = new TxUserService(appUserService);

        final var newPassword = "newPassword";
        final var createBy = "gugu";
        // 트랜잭션이 정상 동작하는지 확인하기 위해 의도적으로 MockUserHistoryDao에서 예외를 발생시킨다.
        assertThrows(DataAccessException.class,
                () -> userService.changePassword(1L, newPassword, createBy));

        final var actual = userService.findById(1L);

        assertThat(actual.getPassword()).isEqualTo("password");
        assertThat(jdbcTemplate.query("select id from user_history", rs -> rs.getLong("id"))).isEmpty();
        assertThat(TransactionSynchronizationManager.getResource(dataSource)).isNull();
    }

    @Test
    void doesNotLogHistoryWhenNoUserRowIsUpdated() {
        final var deletingUserDao = new UserDao(jdbcTemplate) {
            @Override
            public int update(final User user) {
                jdbcTemplate.update("delete from users where id = ?", user.getId());
                return super.update(user);
            }
        };
        final var userHistoryDao = mock(UserHistoryDao.class);
        final var userService = new TxUserService(new AppUserService(deletingUserDao, userHistoryDao));

        final var failure = assertThrows(DataAccessException.class,
                () -> userService.changePassword(1L, "newPassword", "gugu"));

        assertThat(failure).hasMessageContaining("갱신 건수=0");
        verifyNoInteractions(userHistoryDao);
        assertThat(userService.findById(1L).getPassword()).isEqualTo("password");
    }

    @Test
    void keepsCommittedPasswordChangeWhenClosingTheConnectionFails() throws SQLException {
        final var failingDataSource = mock(DataSource.class);
        try (final var realConnection = dataSource.getConnection()) {
            final var failingConnection = mock(Connection.class, delegatesTo(realConnection));
            when(failingDataSource.getConnection()).thenReturn(failingConnection);
            doAnswer(invocation -> {
                realConnection.close();
                throw new SQLException("close failed");
            }).when(failingConnection).close();
            final var transactionJdbcTemplate = new JdbcTemplate(failingDataSource);
            final var userService = new TxUserService(failingDataSource,
                    new AppUserService(new UserDao(transactionJdbcTemplate), new UserHistoryDao(transactionJdbcTemplate)));

            userService.changePassword(1L, "newPassword", "gugu");

            assertThat(TransactionSynchronizationManager.getResource(failingDataSource)).isNull();
        }
        assertThat(userDao.findById(1L).getPassword()).isEqualTo("newPassword");
        assertThat(jdbcTemplate.query("select password from user_history", rs -> rs.getString("password")))
                .containsExactly("newPassword");
    }

    @Test
    void reportsCommitFailureAndRollsBack() throws SQLException {
        final var failingDataSource = mock(DataSource.class);
        final var connection = mock(Connection.class);
        final var commitFailure = new SQLException("commit failed");
        when(failingDataSource.getConnection()).thenReturn(connection);
        doThrow(commitFailure).when(connection).commit();
        final var userService = new TxUserService(failingDataSource, mock(UserService.class));

        final var failure = assertThrows(DataAccessException.class,
                () -> userService.changePassword(1L, "newPassword", "gugu"));

        assertThat(failure).hasCause(commitFailure);
        final var operations = inOrder(connection);
        operations.verify(connection).commit();
        operations.verify(connection).rollback();
        operations.verify(connection).close();
        assertThat(TransactionSynchronizationManager.getResource(failingDataSource)).isNull();
    }
}
