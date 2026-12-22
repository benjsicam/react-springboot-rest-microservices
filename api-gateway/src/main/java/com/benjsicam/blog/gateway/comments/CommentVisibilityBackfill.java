package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.proto.comment.CommentEdge;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.comment.PostVisibility;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import io.grpc.Status;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Brings the comments written before comments carried their post's visibility (comments-svc's post
 * visibility migration) in line with their posts. Until then each counts as on a published post, so
 * that the comments of a draft would show to everyone, and deleting the post's author would leave
 * them behind. The migration cannot do it, as posts and comments live in separate databases. Such a
 * comment has no postAuthor: every comment since gets its post's.
 *
 * <p>It runs in the background each time the gateway starts, and after the first time finds nothing
 * to do in one query. Every replica may run it at once, as each step can run again.
 */
@Component
public class CommentVisibilityBackfill implements SmartLifecycle {

    /** How many comments are looked at in each round. */
    static final int PAGE_SIZE = 100;

    /** How long to wait before trying again when a service fails, as while the stack starts. */
    static final Duration RETRY_DELAY = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(CommentVisibilityBackfill.class);

    private final CommentsServiceBlockingStub comments;
    private final PostsServiceBlockingStub posts;
    private final Duration retryDelay;

    /**
     * The posts brought in line by every attempt: those of an attempt that failed are not looked at
     * again.
     */
    private final Set<String> done = ConcurrentHashMap.newKeySet();

    /**
     * The posts whose comments it wrote, or tried to, without reading the post back after: the
     * write may be undoing a publish or unpublish, and their comments no longer lack their post
     * author, so that the next attempt would not find them by that.
     */
    private final Set<String> unsure = ConcurrentHashMap.newKeySet();

    private ScheduledExecutorService executor;
    private volatile boolean stopped;

    @Autowired
    public CommentVisibilityBackfill(
            CommentsServiceBlockingStub comments, PostsServiceBlockingStub posts) {
        this(comments, posts, RETRY_DELAY);
    }

    CommentVisibilityBackfill(
            CommentsServiceBlockingStub comments,
            PostsServiceBlockingStub posts,
            Duration retryDelay) {
        this.comments = comments;
        this.posts = posts;
        this.retryDelay = retryDelay;
    }

    /**
     * Starts once the gateway is up, not with the other beans: a call made while a service (an
     * in-process one in the tests) is still starting would fail every call on its channel for a
     * second or more after it.
     */
    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        start();
    }

    @Override
    public boolean isAutoStartup() {
        return false;
    }

    /** Starts in the background: the gateway answers meanwhile. */
    @Override
    public synchronized void start() {
        stopped = false;
        executor =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofVirtual().name("comment-visibility-backfill").factory());
        executor.execute(this::attempt);
    }

    /** Stops between two requests, and tries no more. */
    @Override
    public synchronized void stop() {
        stopped = true;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null && !executor.isShutdown();
    }

    /** Runs, and again later if a service fails, until it is done or the gateway stops. */
    void attempt() {
        try {
            run();
            if (!done.isEmpty() && !stopped) {
                log.atInfo()
                        .addKeyValue("posts", done.size())
                        .log("Brought older comments in line with their posts");
            }
        } catch (RuntimeException e) {
            if (stopped) {
                return;
            }
            log.atWarn()
                    .setCause(e)
                    .log(
                            "Failed to bring older comments in line with their posts; trying again later");
            retryLater();
        }
    }

    private synchronized void retryLater() {
        if (!stopped && executor != null) {
            executor.schedule(this::attempt, retryDelay.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /**
     * One attempt, until the gateway stops: the posts it left unsure, then every comment without
     * its post author. Returns how many posts every attempt took. A post that fails is left for the
     * next attempt, so that one whose comments cannot be written does not hold up the others; while
     * a service is down, it stops at once, as every other post would fail the same way.
     *
     * <p>It goes through those comments by id, each page after the last id of the one before: a
     * cursor would not do, as the comments of a page leave the filter once they are brought in
     * line, and reading the first page again would never get past comments that stay without their
     * post author.
     */
    int run() {
        int failed = 0;
        for (String post : new ArrayList<>(unsure)) {
            if (stopped) {
                return done.size();
            }
            failed += bring(post);
        }
        String last = null;
        while (!stopped) {
            ObjectNode where = Json.object().putNull("postAuthor");
            if (last != null) {
                where.set("id", Json.object().put("gt", last));
            }
            List<CommentEdge> edges =
                    comments.findMany(
                                    Query.newBuilder()
                                            .setWhere(Json.write(where))
                                            .setOrderBy(Json.write(List.of(Map.of("id", "asc"))))
                                            .addSelect("id")
                                            .addSelect("post")
                                            .setTake(PAGE_SIZE)
                                            .build())
                            .getEdgesList();
            // A comment on no post (the column allows it, though the gateway never writes one) has
            // no post to follow
            Set<String> pagePosts = new LinkedHashSet<>();
            for (CommentEdge edge : edges) {
                if (!edge.getNode().getPost().isEmpty()) {
                    pagePosts.add(edge.getNode().getPost());
                }
            }
            for (String post : pagePosts) {
                if (stopped) {
                    break;
                }
                failed += bring(post);
            }
            if (edges.size() < PAGE_SIZE) {
                break;
            }
            last = edges.getLast().getNode().getId();
        }
        if (failed > 0) {
            throw new IllegalStateException(
                    "Posts left to bring their comments in line with: " + failed);
        }
        return done.size();
    }

    /**
     * Brings one post's comments in line: 1 if that failed and is left for the next attempt, 0
     * otherwise.
     */
    private int bring(String post) {
        try {
            bringInLine(post);
            done.add(post);
            return 0;
        } catch (RuntimeException e) {
            if (stopped
                    || GrpcErrors.hasCode(
                            e, Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED)) {
                throw e;
            }
            log.atWarn()
                    .setCause(e)
                    .addKeyValue("post", post)
                    .log(
                            "Failed to bring the comments of a post in line with it; trying again later");
            return 1;
        }
    }

    /**
     * Records on every comment of a post whether it is a draft and who wrote it, or deletes them if
     * the post is gone. It reads the post again after each write, and writes again until what it
     * wrote is what the post still is: a publish or unpublish between its read and its write would
     * otherwise be undone by the write, the comments of a draft shown to everyone. Until that read,
     * the post is unsure.
     */
    private void bringInLine(String id) {
        PostVisibility written = null;
        while (true) {
            Optional<Post> post =
                    GrpcErrors.ifFound(() -> posts.findUnique(Id.newBuilder().setId(id).build()));
            if (post.isEmpty()) {
                // Left by a post deleted before deleting a post took its comments with it
                comments.deleteMany(
                        Query.newBuilder().setWhere(Json.whereEquals("post", id)).build());
                unsure.remove(id);
                return;
            }
            boolean draft = !post.get().getPublished();
            String author = post.get().getAuthor();
            if (author.isEmpty()) {
                // A post without an author (the column allows it, though the gateway never writes
                // one) leaves no one to record, and the comments service refuses an empty author:
                // its comments stay as they are
                if (draft) {
                    log.atWarn()
                            .addKeyValue("post", id)
                            .log(
                                    "A draft without an author: its older comments are left as they are");
                }
                unsure.remove(id);
                return;
            }
            if (written != null
                    && written.getDraft() == draft
                    && written.getAuthor().equals(author)) {
                unsure.remove(id);
                return;
            }
            unsure.add(id);
            written =
                    PostVisibility.newBuilder()
                            .setPost(id)
                            .setDraft(draft)
                            .setAuthor(author)
                            .build();
            comments.setPostVisibility(written);
        }
    }
}
