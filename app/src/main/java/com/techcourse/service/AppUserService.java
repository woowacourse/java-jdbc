package com.techcourse.service;

import com.interface21.dao.DataAccessException;
import com.techcourse.dao.UserDao;
import com.techcourse.dao.UserHistoryDao;
import com.techcourse.domain.User;
import com.techcourse.domain.UserHistory;

public class AppUserService implements UserService {

    private final UserDao userDao;
    private final UserHistoryDao userHistoryDao;

    public AppUserService(final UserDao userDao, final UserHistoryDao userHistoryDao) {
        this.userDao = userDao;
        this.userHistoryDao = userHistoryDao;
    }

    @Override
    public User findById(final long id) {
        return userDao.findById(id);
    }

    @Override
    public void save(final User user) {
        userDao.insert(user);
    }

    @Override
    public void changePassword(final long id, final String newPassword, final String createdBy) {
        final var user = userDao.findById(id);
        user.changePassword(newPassword);
        final int updatedRows = userDao.update(user);
        if (updatedRows != 1) {
            throw new DataAccessException("사용자 갱신 결과가 1건이 아닙니다. id=" + id + ", 갱신 건수=" + updatedRows);
        }
        userHistoryDao.log(new UserHistory(user, createdBy));
    }
}
