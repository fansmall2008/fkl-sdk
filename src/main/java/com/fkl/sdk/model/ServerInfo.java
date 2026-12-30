package com.fkl.sdk.model;

/** Server identity returned by {@code /register} and {@code /meta}. */
public record ServerInfo(String name, String version) {
}
