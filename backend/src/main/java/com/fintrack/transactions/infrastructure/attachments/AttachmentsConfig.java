package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.transactions.application.attachments.Attachment;
import com.fintrack.transactions.application.attachments.AttachmentService;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import com.fintrack.transactions.application.attachments.AttachmentStore;
import com.fintrack.transactions.application.attachments.Attachments;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fiação dos comprovantes. */
@Configuration(proxyBeanMethods = false)
class AttachmentsConfig {

    /** Fora do perfil {@code openapi} (sem banco). */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        AttachmentStore attachmentStore(JdbcTemplate jdbc) {
            return new AttachmentStoreJdbc(jdbc);
        }

        @Bean
        AttachmentStorage attachmentStorage(@Value("${fintrack.attachments.dir}") String pasta) {
            return new DiskAttachmentStorage(Path.of(pasta));
        }

        @Bean
        Attachments attachments(AttachmentStore linhas, AttachmentStorage disco, TrilhaDeAuditoria trilha,
                Clock clock, PlatformTransactionManager gerente) {
            return new AttachmentService(linhas, disco, trilha, clock, new TransactionTemplate(gerente));
        }

        @Bean
        OuvintesDosAnexosJdbc ouvintesDosAnexos(AttachmentStore linhas, AttachmentStorage disco) {
            return new OuvintesDosAnexosJdbc(linhas, disco);
        }

        @Bean
        VarreduraDeAnexos varreduraDeAnexos(AttachmentStore linhas, AttachmentStorage disco) {
            return new VarreduraDeAnexos(linhas, disco);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        @Bean
        Attachments attachments() {
            return new Attachments() {
                @Override
                public Attachment add(UUID userId, UUID transactionId, String sentName, byte[] bytes, String ip) {
                    throw semBanco();
                }

                @Override
                public List<Attachment> list(UUID userId, UUID transactionId) {
                    throw semBanco();
                }

                @Override
                public Content open(UUID userId, UUID transactionId, UUID id) {
                    throw semBanco();
                }

                @Override
                public void delete(UUID userId, UUID transactionId, UUID id, String ip) {
                    throw semBanco();
                }
            };
        }

        private static UnsupportedOperationException semBanco() {
            return new UnsupportedOperationException("sem banco no perfil openapi");
        }
    }
}
