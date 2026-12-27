package ru.posts.api.tools;

import java.time.LocalDate;
import ru.posts.persistence.entity.WallAuditGroupProgressEntity;

final class WallAuditProgress {

    private WallAuditProgress() {}

    static boolean fullyChecked(WallAuditGroupProgressEntity progress, LocalDate postedFrom) {
        if (progress == null) {
            return false;
        }
        if (progress.isWallComplete()) {
            return true;
        }
        if (progress.getCheckedUntil() == null || postedFrom == null) {
            return false;
        }
        return !progress.getCheckedUntil().isAfter(postedFrom);
    }
}
