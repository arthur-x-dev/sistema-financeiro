package com.fintrack.users.application.port.in;

import java.util.UUID;

/** Porta de entrada da consulta aos próprios consentimentos. */
public interface ListConsents {

    ConsentOverview list(UUID usuario);
}
