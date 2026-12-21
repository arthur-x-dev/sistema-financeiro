package com.fintrack.users.application;

/** Modo do cadastro (decisão D1 da M-0006). */
public enum SignupMode {
    /** Aberto: qualquer um se cadastra e ninguém vira administrador. */
    OPEN,
    /** O primeiro usuário vira administrador e o cadastro se fecha sozinho. */
    FIRST_USER_ONLY
}
