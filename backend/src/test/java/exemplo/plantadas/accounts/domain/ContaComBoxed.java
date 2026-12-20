package exemplo.plantadas.accounts.domain;

/** R7: Double (caixa) em campo e em construtor. */
public class ContaComBoxed {
    Double saldo;

    ContaComBoxed(Double inicial) {
        this.saldo = inicial;
    }
}
