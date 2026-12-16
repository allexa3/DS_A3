package ro.tuc.ds.support.llm;

/** One earlier message of the conversation given to the LLM as context. fromUser = written by the client. */
public record Turn(boolean fromUser, String text) {
}
