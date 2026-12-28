package ro.rail.server.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.dao.UserDao;

/** UserDao în memorie și o tranzacție „goală”, pentru teste care nu au nevoie de SQLite. */
public final class InMemoryUserDao implements UserDao {

    private final Map<Long, User> users = new TreeMap<>();
    private long nextId = 1;

    /** Tranzacție fictivă: rulează lucrarea direct. */
    public static AuthService.Transactor transactor() {
        return new AuthService.Transactor() {
            @Override
            public <T> T inTransaction(Callable<T> work) {
                try {
                    return work.call();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    @Override
    public synchronized Optional<User> findById(long id) {
        return Optional.ofNullable(users.get(id));
    }

    @Override
    public synchronized Optional<User> findByUsername(String username) {
        return users.values().stream().filter(u -> u.username().equals(username)).findFirst();
    }

    @Override
    public synchronized List<User> findAll() {
        return new ArrayList<>(users.values());
    }

    @Override
    public synchronized User insert(User user) {
        User saved = user.withId(nextId++);
        users.put(saved.id(), saved);
        return saved;
    }

    @Override
    public synchronized boolean update(User user) {
        return users.replace(user.id(), user) != null;
    }

    @Override
    public synchronized boolean updateRole(long id, Role role) {
        User u = users.get(id);
        return u != null && users.replace(id, u.withRole(role)) != null;
    }

    @Override
    public synchronized boolean setActive(long id, boolean active) {
        User u = users.get(id);
        return u != null && users.replace(id, u.withActive(active)) != null;
    }

    @Override
    public synchronized boolean delete(long id) {
        return users.remove(id) != null;
    }
}