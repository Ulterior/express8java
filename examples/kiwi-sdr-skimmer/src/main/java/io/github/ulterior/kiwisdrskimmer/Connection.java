// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;

/** A WebSocket connection that works in the background. All methods but those of the listener are for one thread. */
final class Connection implements WebSocket.Listener {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private final CompletableFuture<WebSocket> connecting;
    private final BlockingQueue<byte[]> received = new LinkedBlockingQueue<>();
    private final ByteArrayOutputStream message = new ByteArrayOutputStream();
    private CompletableFuture<?> sending;
    private volatile boolean open, ended, unknownHost;
    private volatile String reason = "", location;

    /** Starts to connect.
     *
     * @throws IllegalArgumentException if that is not an address */
    Connection(URI address) {
        connecting = CLIENT.newWebSocketBuilder().buildAsync(address, this);
        sending = connecting;
        connecting.whenComplete((socket, error) -> {
            if (error != null) explain(error);
        });
    }

    boolean isOpen() { return open; }
    /** It has ended, and all that was received is read. */
    boolean isClosed() { return ended && received.isEmpty(); }
    /** Why it has ended. */
    String reason() { return reason; }
    /** The name of the receiver is not known on the internet. */
    boolean isUnknownHost() { return unknownHost; }
    /** The address the server names instead, or null. */
    String location() { return location; }

    /** The next message, or null if none comes within ms. */
    byte[] receive(int ms) throws InterruptedException { return received.poll(ms, TimeUnit.MILLISECONDS); }

    void send(String text) { sending = sending.thenCompose(done -> connecting.join().sendText(text, true)); }

    /** Closes the connection, at most CLOSE_MS later. Nothing has to wait for it. */
    CompletableFuture<?> close() {
        if (!open) return connecting.thenAccept(WebSocket::abort).orTimeout(CLOSE_MS, TimeUnit.MILLISECONDS);
        return sending.thenCompose(done -> connecting.join().sendClose(WebSocket.NORMAL_CLOSURE, "")).orTimeout(CLOSE_MS, TimeUnit.MILLISECONDS)
            .whenComplete((done, error) -> connecting.join().abort());
    }

    private void end(String why) {
        if (reason.isEmpty()) reason = why;
        open = false;
        ended = true;
    }

    private void explain(Throwable error) {
        String why = "it cannot be reached";
        for (Throwable e = error; e != null; e = e.getCause()) {
            if (e instanceof UnresolvedAddressException) {
                unknownHost = true;
                why = "the address is unknown";
            }
            if (e instanceof SSLException) why = "it has no valid certificate";
            if (e instanceof WebSocketHandshakeException refusal) {
                HttpResponse<?> answer = refusal.getResponse();
                int status = answer.statusCode();
                if (status >= HTTP_REDIRECT && status < HTTP_ERROR) location = answer.headers().firstValue("Location").orElse(null);
                end("it is no KiwiSDR, or not one for programs (HTTP " + status + ")");
                return;
            }
        }
        end(why);
    }

    // ---- the listener ----------------------------------------------------------------------

    @Override
    public void onOpen(WebSocket socket) {
        open = true;
        socket.request(1);
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
        byte[] part = new byte[data.remaining()];
        data.get(part);
        message.writeBytes(part);
        if (message.size() > MESSAGE_MAX) {
            end("it sent a message that is too long");
            socket.abort();
            return null;
        }
        if (last) {
            received.add(message.toByteArray());
            message.reset();
        }
        socket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        return onBinary(socket, StandardCharsets.UTF_8.encode(data.toString()), last);
    }

    @Override
    public CompletionStage<?> onClose(WebSocket socket, int status, String why) {
        end("it closed the connection");
        return null;
    }

    @Override
    public void onError(WebSocket socket, Throwable error) { end("the connection was lost"); }
}
