package com.chatapp.client;

import com.chatapp.common.Frame;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Scanner;

/**
 * A plain terminal client. Two threads: this one reads keyboard input and
 * writes frames; a daemon thread reads frames and prints them, so incoming
 * broadcasts show up immediately instead of waiting for you to press enter.
 *
 * Usage: java -cp chat-app.jar com.chatapp.client.ChatClient [host] [port]
 */
public class ChatClient {

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 5050;

        Socket socket = new Socket(host, port);
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

        Thread reader = new Thread(() -> {
            try {
                while (true) {
                    String frame = Frame.read(in);
                    System.out.println(render(frame));
                }
            } catch (IOException e) {
                System.out.println("[disconnected from server]");
            }
        });
        reader.setDaemon(true);
        reader.start();

        System.out.println("Connected to " + host + ":" + port);
        System.out.println("Commands: /login <name>   /join <room>   /history [room] [limit]   /quit");
        System.out.println("Anything else you type is sent as a message to your current room.");

        Scanner scanner = new Scanner(System.in);
        String currentRoom = null;

        while (scanner.hasNextLine()) {
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("/login ")) {
                Frame.write(out, "LOGIN|" + line.substring(7).trim());
            } else if (line.startsWith("/join ")) {
                currentRoom = line.substring(6).trim();
                Frame.write(out, "JOIN|" + currentRoom);
            } else if (line.startsWith("/history")) {
                String rest = line.length() > 8 ? line.substring(8).trim() : "";
                String target = rest.isEmpty() ? currentRoom : rest;
                Frame.write(out, "HISTORY|" + (target == null ? "" : target));
            } else if (line.equals("/quit")) {
                Frame.write(out, "QUIT");
                socket.close();
                break;
            } else if (currentRoom != null) {
                Frame.write(out, "MSG|" + currentRoom + "|" + line);
            } else {
                System.out.println("[join a room first: /join <room>]");
            }
        }
    }

    private static String render(String frame) {
        String[] parts = frame.split("\\|", 5);
        return switch (parts[0]) {
            case "MSG" -> {
                long ts = Long.parseLong(parts[3]);
                String time = new SimpleDateFormat("HH:mm:ss").format(new Date(ts));
                yield "[" + time + "] #" + parts[1] + " " + parts[2] + ": " + parts[4];
            }
            case "SYSTEM" -> "* " + parts[1];
            case "ERR" -> "! error (" + parts[1] + "): " + (parts.length > 2 ? parts[2] : "");
            case "JOINED" -> "-- joined #" + parts[1] + " (" + parts[2] + " online)";
            case "HISTORY_END" -> "-- loaded " + parts[2] + " message(s) from #" + parts[1];
            case "OK" -> "-- ok: " + parts[1] + (parts.length > 2 ? " " + parts[2] : "");
            default -> frame;
        };
    }
}
