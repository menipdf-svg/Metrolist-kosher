package com.metrolist.shared.recognition

class NoRecognitionMatchException(
    message: String,
) : IllegalStateException(message)

class RecognitionUserException(
    message: String,
) : IllegalStateException(message)

/** The song was recognized, but it is not by an approved artist, so it must not be shown. */
class RecognitionNotApprovedException : IllegalStateException("Recognized song is not by an approved artist")
