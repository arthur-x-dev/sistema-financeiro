package exemplo.fundacaohttp;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller de teste (M-0029): devolve quem a cadeia de segurança pôs no contexto. Fora de {@code com.fintrack}, não
 * entra no mapeamento da aplicação nem na matriz.
 */
@RestController
@RequestMapping("/api/v1/exemplo")
public class ControladorDeIdentidade {

    @GetMapping("/quem-sou")
    Map<String, Object> quemSou(Authentication autenticacao) {
        return Map.of("nome", autenticacao.getName(),
                "autoridades", autenticacao.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
    }
}
