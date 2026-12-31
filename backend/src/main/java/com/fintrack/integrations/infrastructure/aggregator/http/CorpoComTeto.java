package com.fintrack.integrations.infrastructure.aggregator.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

/** Junta o corpo contando o que chega: passou do teto, para de ler sem guardar o resto. */
final class CorpoComTeto implements HttpResponse.BodySubscriber<byte[]> {

    private final CompletableFuture<byte[]> corpo = new CompletableFuture<>();
    private final ByteArrayOutputStream lido = new ByteArrayOutputStream();
    private final int teto;
    private final AtomicBoolean estourou;
    private Flow.Subscription assinatura;

    CorpoComTeto(int teto, AtomicBoolean estourou) {
        this.teto = teto;
        this.estourou = estourou;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return corpo.minimalCompletionStage();
    }

    @Override
    public void onSubscribe(Flow.Subscription nova) {
        assinatura = nova;
        nova.request(1);
    }

    @Override
    public void onNext(List<ByteBuffer> pedacos) {
        if (corpo.isDone()) {
            return;
        }
        for (ByteBuffer pedaco : pedacos) {
            if (pedaco.remaining() > teto - lido.size()) {
                estourou.set(true);
                corpo.completeExceptionally(new IOException("resposta acima do teto"));
                assinatura.cancel();
                return;
            }
            byte[] bytes = new byte[pedaco.remaining()];
            pedaco.get(bytes);
            lido.writeBytes(bytes);
        }
        assinatura.request(1);
    }

    @Override
    public void onError(Throwable erro) {
        corpo.completeExceptionally(erro);
    }

    @Override
    public void onComplete() {
        corpo.complete(lido.toByteArray());
    }
}
