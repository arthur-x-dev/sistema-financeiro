package com.fintrack.auth.application.port.out;

/** O que se limita, por IP ou por e-mail; cada cota tem o seu teto e a sua janela. */
public enum Cota { LOGIN_POR_IP, CADASTRO_POR_IP, ESQUECI_POR_IP, ESQUECI_POR_EMAIL }
