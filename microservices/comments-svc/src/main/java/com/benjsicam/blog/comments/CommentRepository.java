package com.benjsicam.blog.comments;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CommentRepository extends JpaRepository<CommentEntity, UUID> {

    /** A comment's id and version, to change it only if no one else has since. */
    interface VersionedId {
        UUID getId();

        int getVersion();
    }

    /** The comments of a post that do not yet record its visibility. */
    @Query(
            """
            SELECT comment.id AS id, comment.version AS version
            FROM CommentEntity comment
            WHERE comment.post = :post
              AND (comment.postDraft <> :draft OR comment.postAuthor IS NULL OR comment.postAuthor <> :author)
            """)
    List<VersionedId> findOutOfStep(UUID post, boolean draft, UUID author, Limit limit);

    /**
     * Records the visibility of a comment's post, if the comment is still at this version. Its version and updatedAt
     * stay as they are: the comment itself does not change.
     */
    @Modifying
    @Query(
            """
            UPDATE CommentEntity comment
            SET comment.postDraft = :draft, comment.postAuthor = :author
            WHERE comment.id = :id AND comment.version = :version
            """)
    int setPostVisibility(UUID id, int version, boolean draft, UUID author);
}
