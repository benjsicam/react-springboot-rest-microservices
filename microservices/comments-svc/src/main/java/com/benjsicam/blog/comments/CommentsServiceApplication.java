package com.benjsicam.blog.comments;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** comments-svc: the comments on the blog's posts, served over gRPC. */
@SpringBootApplication
public class CommentsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CommentsServiceApplication.class, args);
    }
}
