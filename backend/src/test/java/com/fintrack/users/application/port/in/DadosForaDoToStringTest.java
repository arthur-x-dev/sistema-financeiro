package com.fintrack.users.application.port.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.out.AccountDeletionStore.ContaVencida;
import com.fintrack.users.application.port.out.NovoUsuario;
import com.fintrack.users.domain.event.AccountPurging;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** M-0037: o que não sai no {@code toString()} dos objetos de {@code users} (vai a log e a mensagem de exceção). */
@Tag("lgpd")
class DadosForaDoToStringTest {

    private static final String DADO = "test-marcador-sensivel";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    static Stream<Object> objetos() {
        return Stream.of(
                new RegisterUserCommand(DADO, DADO, DADO, Set.of(), DADO),
                new RequestAccountDeletionCommand(ID, DADO, DADO),
                new RequestDataExportCommand(ID, DADO, DADO),
                new UpdateProfileCommand(ID, 1, DADO, DADO, DADO, DADO),
                new UserProfile(ID, DADO, DADO, List.of(), "pt-BR", "UTC", 1),
                new VerifiedUser(ID, List.of(), DADO),
                new NovoUsuario(ID, DADO, DADO, DADO, List.of(), Instant.EPOCH),
                new AccountPurging(ID, DADO),
                new ContaVencida(ID, DADO),
                new com.fintrack.categories.application.port.in.Category(ID, DADO,
                        com.fintrack.categories.application.port.in.Category.Kind.EXPENSE, null, false, 0),
                new com.fintrack.categories.application.port.in.CreateCategory.Command(ID, DADO,
                        com.fintrack.categories.application.port.in.Category.Kind.EXPENSE, null, DADO),
                new com.fintrack.categories.application.port.in.RenameCategory.Command(ID, ID, 0, DADO, DADO),
                // M-0051: o padrão da regra e o texto que se categoriza
                new com.fintrack.categories.application.port.in.CategoryRule(ID,
                        com.fintrack.categories.application.port.in.CategoryRule.MatchField.MERCHANT,
                        com.fintrack.categories.application.port.in.CategoryRule.MatchType.EQUALS, DADO, ID, 0,
                        com.fintrack.categories.application.port.in.CategoryRule.Source.USER, 0),
                new com.fintrack.categories.application.port.in.CreateCategoryRule.Command(ID,
                        com.fintrack.categories.application.port.in.CategoryRule.MatchField.MERCHANT,
                        com.fintrack.categories.application.port.in.CategoryRule.MatchType.EQUALS, DADO, ID, 0, DADO),
                new com.fintrack.categories.application.port.in.UpdateCategoryRule.Command(ID, ID, 0, null, null, DADO,
                        null, null, DADO),
                new com.fintrack.categories.application.port.in.Categorizer.Text(ID, DADO, DADO),
                // M-0052: o texto que se aprende
                new com.fintrack.categories.application.port.in.LearnCategory.Command(ID, DADO, DADO, ID, DADO));
    }

    @ParameterizedTest
    @MethodSource("objetos")
    void deve_dizer_o_tipo_sem_o_dado_no_toString(Object objeto) {
        // prova: sem senha, hash, carimbo, e-mail, nome nem IP · mata: toString do record; texto vazio
        assertThat(objeto.toString()).startsWith(objeto.getClass().getSimpleName() + "[")
                .doesNotContain(DADO);
    }
}
