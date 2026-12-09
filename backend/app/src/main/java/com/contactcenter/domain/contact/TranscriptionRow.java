package com.contactcenter.domain.contact;

import java.util.UUID;

/** One row of {@code contact_transcription}. */
record TranscriptionRow(UUID transcriptionId, String content, String language) {
}
