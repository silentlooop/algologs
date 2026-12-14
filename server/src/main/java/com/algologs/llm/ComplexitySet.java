package com.algologs.llm;

/** Best / average / worst time complexity plus auxiliary space. */
public record ComplexitySet(Big best, Big average, Big worst, Big space) {

    /** True when every case is set (the model may omit fields in malformed output). */
    public boolean isComplete() {
        return best != null && average != null && worst != null && space != null;
    }
}
