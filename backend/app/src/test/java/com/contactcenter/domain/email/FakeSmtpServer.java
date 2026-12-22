package com.contactcenter.domain.email;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal SMTP server on a loopback socket for the BE-401 tests (real threads and sockets, no JavaMail mocking).
 * Each accepted connection takes the next scripted {@link Behavior}; when the script is empty the last one repeats.
 */
final class FakeSmtpServer implements AutoCloseable {

    enum Behavior {
        /** Accepts the TCP connection and never sends the greeting. */
        SILENT_AT_GREETING,
        /** Speaks SMTP correctly up to the DATA command (354), reads the body, then goes silent. */
        SILENT_AFTER_DATA,
        /** Speaks SMTP correctly and accepts the message. */
        ACCEPT_MESSAGE
    }

    private final ServerSocket serverSocket;
    private final ConcurrentLinkedQueue<Behavior> script = new ConcurrentLinkedQueue<>();
    private final List<Socket> open = new ArrayList<>();
    private final AtomicInteger connections = new AtomicInteger();
    private final AtomicInteger dataCommands = new AtomicInteger();
    private final AtomicInteger acceptedMessages = new AtomicInteger();
    private volatile Behavior last = Behavior.ACCEPT_MESSAGE;
    private volatile boolean closed;

    FakeSmtpServer(Behavior... behaviors) throws IOException {
        serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        script.addAll(List.of(behaviors));
        Thread acceptor = new Thread(this::acceptLoop, "fake-smtp-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    int port() {
        return serverSocket.getLocalPort();
    }

    int connections() {
        return connections.get();
    }

    int dataCommands() {
        return dataCommands.get();
    }

    int acceptedMessages() {
        return acceptedMessages.get();
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket socket = serverSocket.accept();
                Behavior behavior = script.poll();
                if (behavior == null) {
                    behavior = last;
                }
                last = behavior;
                connections.incrementAndGet();
                synchronized (open) {
                    open.add(socket);
                }
                Behavior b = behavior;
                Thread t = new Thread(() -> serve(socket, b), "fake-smtp-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return; // closed
            }
        }
    }

    private void serve(Socket socket, Behavior behavior) {
        try {
            if (behavior == Behavior.SILENT_AT_GREETING) {
                socket.getInputStream().read(); // hold the connection open until the client gives up
                return;
            }
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            OutputStream out = socket.getOutputStream();
            reply(out, "220 fake.smtp ESMTP");
            String line;
            while ((line = in.readLine()) != null) {
                String cmd = line.toUpperCase();
                if (cmd.startsWith("EHLO") || cmd.startsWith("HELO")) {
                    reply(out, "250-fake.smtp\r\n250 AUTH PLAIN");
                } else if (cmd.startsWith("AUTH")) {
                    if (cmd.trim().equals("AUTH PLAIN")) {
                        reply(out, "334 ");
                        in.readLine();
                    }
                    reply(out, "235 2.7.0 ok");
                } else if (cmd.startsWith("MAIL FROM") || cmd.startsWith("RCPT TO")) {
                    reply(out, "250 ok");
                } else if (cmd.startsWith("DATA")) {
                    dataCommands.incrementAndGet();
                    reply(out, "354 go ahead");
                    while ((line = in.readLine()) != null && !line.equals(".")) {
                        // consume the message body
                    }
                    if (behavior == Behavior.SILENT_AFTER_DATA) {
                        socket.getInputStream().read(); // never answers the end of data
                        return;
                    }
                    acceptedMessages.incrementAndGet();
                    reply(out, "250 queued");
                } else if (cmd.startsWith("QUIT")) {
                    reply(out, "221 bye");
                    return;
                } else {
                    reply(out, "250 ok");
                }
            }
        } catch (IOException ignored) {
            // client went away
        }
    }

    private static void reply(OutputStream out, String text) throws IOException {
        out.write((text + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Override
    public void close() throws IOException {
        closed = true;
        serverSocket.close();
        synchronized (open) {
            for (Socket s : open) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // best effort
                }
            }
        }
    }
}
