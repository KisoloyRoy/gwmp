package com.greenwave.work.shared;

/** Limits shared by more than one module. */
public final class Limits {

	/** Deepest place-tree walk; a backstop against a parent cycle. */
	public static final int MAX_TREE_DEPTH = 64;

	private Limits() {
	}
}
