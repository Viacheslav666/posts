package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vk_contest_attempts")
public class VkContestAttemptEntity extends BaseUuidEntity {

    @Column(name = "contest_id", nullable = false)
    private UUID contestId;

    @Column(name = "vk_user_id", nullable = false)
    private String vkUserId;

    @Column(name = "comment_id")
    private String commentId;

    @Column(name = "move_text")
    private String moveText;

    @Column(name = "result_status", nullable = false)
    private String resultStatus;

    @Column(name = "prize_won")
    private String prizeWon;

    @Column(name = "reply_text")
    private String replyText;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public UUID getContestId() {
        return contestId;
    }

    public void setContestId(UUID contestId) {
        this.contestId = contestId;
    }

    public String getVkUserId() {
        return vkUserId;
    }

    public void setVkUserId(String vkUserId) {
        this.vkUserId = vkUserId;
    }

    public String getCommentId() {
        return commentId;
    }

    public void setCommentId(String commentId) {
        this.commentId = commentId;
    }

    public String getMoveText() {
        return moveText;
    }

    public void setMoveText(String moveText) {
        this.moveText = moveText;
    }

    public String getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(String resultStatus) {
        this.resultStatus = resultStatus;
    }

    public String getPrizeWon() {
        return prizeWon;
    }

    public void setPrizeWon(String prizeWon) {
        this.prizeWon = prizeWon;
    }

    public String getReplyText() {
        return replyText;
    }

    public void setReplyText(String replyText) {
        this.replyText = replyText;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
