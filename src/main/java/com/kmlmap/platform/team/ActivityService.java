package com.kmlmap.platform.team;

import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.platform.core.Db;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** The audit log (who did what, and when) and the messages shown to other people about it. */
@Service
public class ActivityService {

    private final Db db;

    public ActivityService(Db db) {
        this.db = db;
    }

    public record Entry(String kind, String summary, String userName, Instant createdAt) {
    }

    public record Notification(long id, String kind, String message, String link, Instant createdAt, Instant readAt) {
    }

    public void log(AccessService.Land land, String kind, String summary) {
        AppUser user = CurrentUser.require();
        db.run("INSERT INTO activity_log (user_id, user_name, owner_id, file_id, feature_index, kind, summary, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", user.id(), user.fullName(), land.ownerId(), land.fileId(),
                land.featureIndex(), kind, cut(summary), Db.now());
    }

    public void logProject(long projectId, long ownerId, String kind, String summary) {
        AppUser user = CurrentUser.require();
        db.run("INSERT INTO activity_log (user_id, user_name, owner_id, project_id, kind, summary, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", user.id(), user.fullName(), ownerId, projectId, kind, cut(summary), Db.now());
    }

    /** Tells each account once; the person who did it is left out. */
    public void notify(Collection<Long> users, String kind, String message, String link) {
        long self = CurrentUser.id();
        users.stream().distinct().filter(u -> u != self).forEach(u -> db.run("INSERT INTO notifications (user_id, kind, "
                + "message, link, created_at) VALUES (?, ?, ?, ?, ?)", u, kind, cut(message), link, Db.now()));
    }

    public List<Entry> ofLand(AccessService.Land land, int limit) {
        return db.list(Entry.class, "SELECT kind, summary, user_name, created_at FROM activity_log WHERE file_id = ? "
                + "AND feature_index = ? ORDER BY created_at DESC, id DESC LIMIT ?", land.fileId(), land.featureIndex(), limit);
    }

    public List<Entry> ofProject(long projectId, int limit) {
        return db.list(Entry.class, """
                SELECT kind, summary, user_name, created_at FROM activity_log a WHERE a.project_id = ? OR EXISTS (
                    SELECT 1 FROM project_lands pl WHERE pl.project_id = ? AND pl.file_id = a.file_id
                    AND pl.feature_index = a.feature_index AND a.created_at >= pl.added_at)
                ORDER BY created_at DESC, id DESC LIMIT ?""", projectId, projectId, limit);
    }

    public List<Notification> notifications(int limit) {
        return db.list(Notification.class, "SELECT id, kind, message, link, created_at, read_at FROM notifications "
                + "WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT ?", CurrentUser.id(), limit);
    }

    public long unread() {
        return db.count("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND read_at IS NULL", CurrentUser.id());
    }

    public void markRead() {
        db.run("UPDATE notifications SET read_at = ? WHERE user_id = ? AND read_at IS NULL", Db.now(), CurrentUser.id());
    }

    private static String cut(String s) {
        return s.length() > 500 ? s.substring(0, 499) + "…" : s;
    }
}
