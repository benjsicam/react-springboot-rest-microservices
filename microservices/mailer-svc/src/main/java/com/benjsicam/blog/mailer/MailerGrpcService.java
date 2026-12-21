package com.benjsicam.blog.mailer;

import com.benjsicam.blog.proto.mailer.MailerServiceGrpc;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.benjsicam.blog.proto.mailer.SendMailPayload;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

/**
 * The MailerService: renders a template with its data (JSON) and sends it to one address. Neither
 * the address nor the data is logged.
 */
@GrpcService
public class MailerGrpcService extends MailerServiceGrpc.MailerServiceImplBase {

    private final Mailer mailer;

    public MailerGrpcService(Mailer mailer) {
        this.mailer = mailer;
    }

    @Override
    public void send(SendMailInput input, StreamObserver<SendMailPayload> responses) {
        mailer.send(MailRequests.parse(input));
        responses.onNext(SendMailPayload.newBuilder().setIsSent(true).build());
        responses.onCompleted();
    }
}
