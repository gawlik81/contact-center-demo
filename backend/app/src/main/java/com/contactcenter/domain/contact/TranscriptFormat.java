package com.contactcenter.domain.contact;

import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Segment;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Source;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Speaker;

import java.util.ArrayList;
import java.util.List;

/**
 * Text format of {@code contact_transcription.content}. The table has no source column: a bot conversation (BE-307)
 * is recognised by the speaker label it starts with, anything else is the transcript of a recording, which does not
 * tell speakers apart.
 */
public final class TranscriptFormat {

    public static final String BOT_LABEL = "Bot: ";
    public static final String CUSTOMER_LABEL = "Klient: ";

    private TranscriptFormat() {
    }

    /** True for the transcript of a bot conversation (BE-307): it starts with a speaker label. */
    public static boolean isBotTranscript(String content) {
        return content != null && speakerOf(content) != null;
    }

    static ContactTranscriptionResponse toResponse(TranscriptionRow row) {
        boolean voicebot = speakerOf(row.content()) != null;
        return new ContactTranscriptionResponse(
                row.transcriptionId(),
                voicebot ? Source.VOICEBOT : Source.RECORDING,
                row.language(),
                voicebot ? turns(row.content()) : List.of(new Segment(null, row.content())));
    }

    /** A line without a label continues the previous turn: a message may contain line breaks. */
    private static List<Segment> turns(String content) {
        List<Segment> segments = new ArrayList<>();
        Speaker speaker = null;
        StringBuilder text = new StringBuilder();
        for (String line : content.split("\n", -1)) {
            Speaker next = speakerOf(line);
            if (next == null) {
                text.append('\n').append(line);
                continue;
            }
            if (speaker != null) {
                segments.add(new Segment(speaker, text.toString()));
            }
            speaker = next;
            text.setLength(0);
            text.append(line.substring(next == Speaker.BOT ? BOT_LABEL.length() : CUSTOMER_LABEL.length()));
        }
        segments.add(new Segment(speaker, text.toString()));
        return List.copyOf(segments);
    }

    private static Speaker speakerOf(String line) {
        if (line.startsWith(BOT_LABEL)) {
            return Speaker.BOT;
        }
        return line.startsWith(CUSTOMER_LABEL) ? Speaker.CUSTOMER : null;
    }
}
