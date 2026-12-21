package com.benjsicam.blog.gateway.grpc;

import com.benjsicam.blog.proto.comment.CommentsServiceGrpc;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.mailer.MailerServiceGrpc;
import com.benjsicam.blog.proto.mailer.MailerServiceGrpc.MailerServiceBlockingStub;
import com.benjsicam.blog.proto.post.PostsServiceGrpc;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import com.benjsicam.blog.proto.search.SearchServiceGrpc;
import com.benjsicam.blog.proto.search.SearchServiceGrpc.SearchServiceBlockingStub;
import com.benjsicam.blog.proto.user.UsersServiceGrpc;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import io.grpc.Channel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;

/**
 * The clients of the microservices, over the channels of application.yaml ({@code USERS_SVC_URL},
 * ...). They block: the gateway serves each request on a virtual thread. Every call carries the
 * request's id and gets a deadline (see blog-platform's GrpcClientCallInterceptor).
 */
@Configuration(proxyBeanMethods = false)
public class GrpcClientsConfiguration {

    /** The names of the channels, which the readiness probe checks too. */
    public static final String USERS = "users";

    public static final String POSTS = "posts";
    public static final String COMMENTS = "comments";
    public static final String MAILER = "mailer";
    public static final String SEARCH = "search";

    /**
     * The channels that the readiness probe checks: every microservice but search-svc, which only
     * search needs.
     */
    public static final List<String> REQUIRED = List.of(USERS, POSTS, COMMENTS, MAILER);

    /** One channel for each microservice, which its client and the readiness probe share. */
    public static final class ServiceChannels {

        private final Map<String, Channel> channels = new LinkedHashMap<>();

        ServiceChannels(GrpcChannelFactory factory, List<String> names) {
            for (String name : names) {
                channels.put(name, factory.createChannel(name));
            }
        }

        public Channel get(String name) {
            Channel channel = channels.get(name);
            if (channel == null) {
                throw new IllegalArgumentException("No channel named " + name);
            }
            return channel;
        }
    }

    @Bean
    ServiceChannels serviceChannels(GrpcChannelFactory factory) {
        return new ServiceChannels(factory, List.of(USERS, POSTS, COMMENTS, MAILER, SEARCH));
    }

    @Bean
    UsersServiceBlockingStub usersService(ServiceChannels channels) {
        return UsersServiceGrpc.newBlockingStub(channels.get(USERS));
    }

    @Bean
    PostsServiceBlockingStub postsService(ServiceChannels channels) {
        return PostsServiceGrpc.newBlockingStub(channels.get(POSTS));
    }

    @Bean
    CommentsServiceBlockingStub commentsService(ServiceChannels channels) {
        return CommentsServiceGrpc.newBlockingStub(channels.get(COMMENTS));
    }

    @Bean
    MailerServiceBlockingStub mailerService(ServiceChannels channels) {
        return MailerServiceGrpc.newBlockingStub(channels.get(MAILER));
    }

    @Bean
    SearchServiceBlockingStub searchService(ServiceChannels channels) {
        return SearchServiceGrpc.newBlockingStub(channels.get(SEARCH));
    }
}
