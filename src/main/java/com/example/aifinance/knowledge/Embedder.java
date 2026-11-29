package com.example.aifinance.knowledge;

import java.util.List;

/** Turns texts into vectors, one per text, in order. */
public interface Embedder {

    List<float[]> embed(List<String> texts);
}
