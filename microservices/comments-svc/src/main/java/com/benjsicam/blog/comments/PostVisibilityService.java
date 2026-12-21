package com.benjsicam.blog.comments;

import com.benjsicam.blog.comments.CommentRepository.VersionedId;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.proto.comment.Comment;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

/** Records, on every comment of a post, whether the post is a draft and who wrote it. */
@Service
public class PostVisibilityService {

    /** How many comments are looked up, uncached and updated at a time. */
    public static final int BATCH_SIZE = 500;

    private final CommentRepository comments;
    private final RecordStore<CommentEntity, Comment> store;

    public PostVisibilityService(
            CommentRepository comments, RecordStore<CommentEntity, Comment> store) {
        this.comments = comments;
        this.store = store;
    }

    /**
     * In batches, each uncaching the comments it changes; a changed comment no longer matches, so
     * the loop ends once none is left. Each is written only if its version is still the one read,
     * so that an edit in between keeps its updatedAt; such a comment still differs, and the next
     * batch takes it again. Returns how many changed.
     */
    public int setPostVisibility(UUID post, boolean draft, UUID author) {
        int updated = 0;
        while (true) {
            List<VersionedId> batch =
                    store.inTransaction(manager ->
                            comments.findOutOfStep(post, draft, author, Limit.of(BATCH_SIZE)));
            if (batch.isEmpty()) {
                return updated;
            }
            List<String> ids = batch.stream().map(comment -> comment.getId().toString()).toList();
            int changed =
                    store.cache()
                            .write(
                                    store.cacheName(),
                                    ids,
                                    () ->
                                            store.inTransaction(manager -> {
                                                int count = 0;
                                                for (VersionedId comment : batch) {
                                                    count +=
                                                            comments.setPostVisibility(
                                                                    comment.getId(),
                                                                    comment.getVersion(),
                                                                    draft,
                                                                    author);
                                                }
                                                return count;
                                            }));
            updated += changed;
            if (batch.size() < BATCH_SIZE && changed == batch.size()) {
                return updated;
            }
        }
    }
}
