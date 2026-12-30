package com.fintrack.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * As regras R1 a R12 (ADR-0001 seção 2 e ADR-0002 seção 7), parametrizadas pelo pacote raiz: {@code com.fintrack}
 * sobre o código de produção e {@code exemplo.plantadas} sobre as violações plantadas
 * ({@code FintrackArchRulesTest}), que provam que cada regra morde.
 */
final class FintrackArchRules {

    static final List<String> MODULOS = List.of(
            "auth", "users", "accounts", "transactions", "categories", "budgets", "integrations", "notifications",
            "reports");

    /**
     * Módulos do ADR-0001 que ainda não têm nenhuma classe: só as regras deles podem não casar nada (M-0046). Quem faz
     * um módulo nascer o tira daqui, na expectativa; o {@code ArchitectureRulesTest} cobra a lista nos dois sentidos.
     */
    static final Set<String> NAO_NASCIDOS = Set.of(
            "budgets", "reports");

    private static final Set<String> PONTO_FLUTUANTE = Set.of("double", "float", "java.lang.Double", "java.lang.Float");

    private FintrackArchRules() {
    }

    // ---- R1 -------------------------------------------------------------------------------------------------

    static ArchRule r1(String raiz) {
        return noClasses().that().resideInAPackage(raiz + "..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..", "jakarta.persistence..",
                        raiz + "..api..", raiz + "..application..", raiz + "..infrastructure..")
                .as("R1: domain não depende de Spring, JPA, api, application nem infrastructure");
    }

    // ---- R2 -------------------------------------------------------------------------------------------------

    static ArchRule r2(String raiz) {
        return noClasses().that().resideInAPackage(raiz + "..application..")
                .should().dependOnClassesThat().resideInAnyPackage(raiz + "..api..", raiz + "..infrastructure..")
                .as("R2: application não depende de api nem de infrastructure");
    }

    // ---- R3 -------------------------------------------------------------------------------------------------

    static ArchRule r3(String raiz) {
        ArchRule semInfra = noClasses().that().resideInAPackage(raiz + "..api..")
                .should().dependOnClassesThat().resideInAPackage(raiz + "..infrastructure..")
                .as("R3a: api não depende de infrastructure");
        ArchRule semEntity = methods().that().areDeclaredInClassesThat().resideInAPackage(raiz + "..api..")
                .and().arePublic()
                .should(naoTerEntityNaAssinatura())
                .as("R3b: nenhuma @Entity em assinatura pública de api");
        return CompositeArchRule.of(semInfra).and(semEntity).as("R3: api não toca infrastructure nem expõe @Entity");
    }

    private static ArchCondition<JavaMethod> naoTerEntityNaAssinatura() {
        return new ArchCondition<>("não ter @Entity no retorno nem nos parâmetros") {
            @Override
            public void check(JavaMethod metodo, ConditionEvents eventos) {
                Set<JavaClass> tipos = new java.util.LinkedHashSet<>(metodo.getReturnType().getAllInvolvedRawTypes());
                metodo.getParameterTypes().forEach(p -> tipos.addAll(p.getAllInvolvedRawTypes()));
                for (JavaClass tipo : tipos) {
                    if (tipo.isAnnotatedWith("jakarta.persistence.Entity")) {
                        eventos.add(SimpleConditionEvent.violated(metodo,
                                metodo.getFullName() + " expõe a @Entity " + tipo.getName()));
                    }
                }
            }
        };
    }

    // ---- R4 -------------------------------------------------------------------------------------------------

    static ArchRule r4(String raiz) {
        CompositeArchRule regra = null;
        for (String modulo : MODULOS) {
            ArchRule porModulo = noClasses().that().resideInAPackage(raiz + "." + modulo + "..")
                    .should().dependOnClassesThat(deOutroModuloForaDaApiPublica(raiz, modulo))
                    .as("R4: " + modulo + " só usa application.port.in e domain.event dos outros módulos")
                    .allowEmptyShould(podeFicarVazio(raiz, modulo));
            regra = regra == null ? CompositeArchRule.of(porModulo) : regra.and(porModulo);
        }
        ArchRule sharedIsolado = noClasses().that().resideInAPackage(raiz + ".shared..")
                .should().dependOnClassesThat(describe("de qualquer módulo",
                        c -> MODULOS.stream().anyMatch(m -> pertence(c, raiz, m))))
                .as("R4: shared não acessa nenhum módulo");
        return regra.and(sharedIsolado).as("R4: fronteiras entre módulos");
    }

    private static DescribedPredicate<JavaClass> deOutroModuloForaDaApiPublica(String raiz, String proprio) {
        return describe("de outro módulo fora de application.port.in e domain.event", c ->
                MODULOS.stream().anyMatch(outro -> !outro.equals(proprio) && pertence(c, raiz, outro))
                        && !c.getPackageName().contains(".application.port.in")
                        && !c.getPackageName().contains(".domain.event"));
    }

    /** As violações plantadas não têm todos os módulos: lá, o pacote de um módulo pode não existir. */
    private static boolean podeFicarVazio(String raiz, String modulo) {
        return !raiz.equals("com.fintrack") || NAO_NASCIDOS.contains(modulo);
    }

    private static boolean pertence(JavaClass c, String raiz, String modulo) {
        String pacote = c.getPackageName();
        return pacote.equals(raiz + "." + modulo) || pacote.startsWith(raiz + "." + modulo + ".");
    }

    // ---- R5 -------------------------------------------------------------------------------------------------

    static ArchRule r5(String raiz) {
        return SlicesRuleDefinition.slices().matching(raiz + ".(*)..").should().beFreeOfCycles()
                .as("R5: sem ciclo entre módulos");
    }

    // ---- R6 -------------------------------------------------------------------------------------------------

    static ArchRule r6(String raiz) {
        ArchRule soLe = noClasses().that().resideInAPackage(raiz + ".reports..")
                .should().dependOnClassesThat(describe("de outro módulo que não seja uma *Query", c ->
                        MODULOS.stream().anyMatch(m -> !m.equals("reports") && pertence(c, raiz, m))
                                && !(c.getPackageName().contains(".application.port.in")
                                        && c.getName().split("\\$")[0].endsWith("Query"))))
                .as("R6a: reports só lê (*Query)")
                .allowEmptyShould(podeFicarVazio(raiz, "reports"));
        ArchRule ninguemDependeDeReports = noClasses()
                .that().resideInAPackage(raiz + "..").and().resideOutsideOfPackage(raiz + ".reports..")
                .should().dependOnClassesThat().resideInAPackage(raiz + ".reports..")
                .as("R6b: nenhum módulo depende de reports");
        return CompositeArchRule.of(soLe).and(ninguemDependeDeReports).as("R6: reports é folha e somente leitura");
    }

    // ---- R7 -------------------------------------------------------------------------------------------------

    static ArchRule r7(String raiz) {
        String[] pacotes = {
            raiz + ".transactions.domain..", raiz + ".accounts.domain..", raiz + ".budgets.domain..", raiz + ".shared.."};
        ArchRule campos = fields().that().areDeclaredInClassesThat(resideInAnyPackage(pacotes))
                .should(new ArchCondition<JavaField>("não ter tipo de ponto flutuante") {
                    @Override
                    public void check(JavaField campo, ConditionEvents eventos) {
                        if (PONTO_FLUTUANTE.contains(campo.getRawType().getName())) {
                            eventos.add(SimpleConditionEvent.violated(campo, campo.getFullName() + " é ponto flutuante"));
                        }
                    }
                }).as("R7a: sem double/float em campo");
        ArchRule parametros = codeUnits().that().areDeclaredInClassesThat(resideInAnyPackage(pacotes))
                .should(new ArchCondition<JavaCodeUnit>("não ter parâmetro de ponto flutuante") {
                    @Override
                    public void check(JavaCodeUnit unidade, ConditionEvents eventos) {
                        unidade.getRawParameterTypes().stream()
                                .filter(t -> PONTO_FLUTUANTE.contains(t.getName()))
                                .forEach(t -> eventos.add(SimpleConditionEvent.violated(unidade,
                                        unidade.getFullName() + " recebe " + t.getName())));
                    }
                }).as("R7b: sem double/float em parâmetro");
        return CompositeArchRule.of(campos).and(parametros)
                .as("R7: nenhum double/float em domain de transactions, accounts, budgets e em shared");
    }

    // ---- R8 -------------------------------------------------------------------------------------------------

    static ArchRule r8(String raiz) {
        DescribedPredicate<JavaClass> controller = describe("controller", c ->
                c.isAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                        || c.isAnnotatedWith("org.springframework.stereotype.Controller"));
        return noClasses().that(controller).and().resideInAPackage(raiz + "..")
                .should().dependOnClassesThat(describe("um Repository", c ->
                        c.getSimpleName().endsWith("Repository")
                                || c.isAssignableTo("org.springframework.data.repository.Repository")))
                .as("R8: controllers não injetam Repository");
    }

    // ---- R9 -------------------------------------------------------------------------------------------------

    static ArchRule r9(String raiz) {
        DescribedPredicate<JavaClass> configuracaoDoClock = describe("a @Configuration que cria o bean Clock", c ->
                c.isAnnotatedWith("org.springframework.context.annotation.Configuration")
                        && c.getMethods().stream().anyMatch(m -> m.getRawReturnType().isEquivalentTo(java.time.Clock.class)));
        return classes().that().resideInAPackage(raiz + "..").and(DescribedPredicate.not(configuracaoDoClock))
                .should(chamar("o relógio do sistema (use o bean Clock)", FintrackArchRules::leOSistema))
                .as("R9: só o bean Clock lê o relógio do sistema");
    }

    private static boolean leOSistema(JavaMethodCall c) {
        String dono = c.getTargetOwner().getFullName();
        String metodo = c.getName();
        boolean semClock = c.getTarget().getRawParameterTypes().stream()
                .noneMatch(t -> t.getName().equals("java.time.Clock"));
        if (Set.of("java.time.Instant", "java.time.LocalDate", "java.time.LocalDateTime", "java.time.ZonedDateTime",
                "java.time.OffsetDateTime").contains(dono)) {
            return metodo.equals("now") && semClock;
        }
        if (dono.equals("java.lang.System")) {
            return metodo.equals("currentTimeMillis");
        }
        return dono.equals("java.time.Clock") && metodo.startsWith("system");
    }

    // ---- R10 ------------------------------------------------------------------------------------------------

    static ArchRule r10(String raiz) {
        return classes().that().resideInAPackage(raiz + "..")
                .should(chamar("Thread.sleep", c -> c.getTargetOwner().isAssignableTo(Thread.class)
                        && c.getName().equals("sleep")))
                .as("R10: teste não chama Thread.sleep (use Awaitility)");
    }

    // ---- R11 ------------------------------------------------------------------------------------------------

    static ArchRule r11(String raiz) {
        return methods().that().areDeclaredInClassesThat().resideInAPackage(raiz + "..")
                .and().areAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
                .should().beAnnotatedWith("net.javacrumbs.shedlock.spring.annotation.SchedulerLock")
                .as("R11: todo @Scheduled tem @SchedulerLock");
    }

    // ---- R12 ------------------------------------------------------------------------------------------------

    static ArchRule r12(String raiz) {
        return noClasses().that().resideInAPackage(raiz + "..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.fintrack.testsupport..", "org.junit..", "org.mockito..")
                .as("R12: código de produção não depende de testsupport, JUnit nem Mockito");
    }

    // ---- R13 ------------------------------------------------------------------------------------------------

    /**
     * M-0029 (fase-1, regra 4): {@code security} fica fora dos módulos, só monta a cadeia de filtros e, deles, só conhece
     * {@code auth.application.port.in}; e nenhum outro pacote depende dele.
     */
    static ArchRule r13(String raiz) {
        ArchRule soAPorta = noClasses().that().resideInAPackage(raiz + ".security..")
                .should().dependOnClassesThat(describe("de um módulo, fora de auth.application.port.in", c ->
                        MODULOS.stream().anyMatch(m -> pertence(c, raiz, m))
                                && !c.getPackageName().equals(raiz + ".auth.application.port.in")))
                .as("R13a: security só consome auth.application.port.in");
        ArchRule ninguemDepende = noClasses()
                .that().resideInAPackage(raiz + "..").and().resideOutsideOfPackage(raiz + ".security..")
                .should().dependOnClassesThat().resideInAPackage(raiz + ".security..")
                .as("R13b: ninguém depende de security");
        return CompositeArchRule.of(soAPorta).and(ninguemDepende).as("R13: fronteira de security");
    }

    // ---- R14 ------------------------------------------------------------------------------------------------

    /**
     * M-0059 (Fase 3, seção 3.2): só o pacote do adaptador conhece o adaptador. Fora dele ninguém depende dele, e ele,
     * do projeto, só vê as portas, os tipos do domínio, {@code aggregator.http} e {@code shared}. E o domínio de
     * {@code integrations} não conhece HTTP (o Spring já é da R1).
     */
    static ArchRule r14(String raiz) {
        String agregador = raiz + ".integrations.infrastructure.aggregator.";
        ArchRule fronteira = classes().that().resideInAPackage(raiz + "..")
                .should(new ArchCondition<JavaClass>("respeitar a fronteira do adaptador") {
                    @Override
                    public void check(JavaClass origem, ConditionEvents eventos) {
                        String de = adaptador(origem, agregador);
                        for (var dependencia : origem.getDirectDependenciesFromSelf()) {
                            JavaClass alvo = dependencia.getTargetClass().getBaseComponentType();
                            String para = adaptador(alvo, agregador);
                            boolean proibida = para != null && !para.equals(de)
                                    || de != null && para == null && alvo.getPackageName().startsWith(raiz + ".")
                                            && !permitidaAoAdaptador(alvo, raiz);
                            if (proibida) {
                                eventos.add(SimpleConditionEvent.violated(dependencia, dependencia.getDescription()));
                            }
                        }
                    }
                }).as("R14a: fronteira dos adaptadores do agregador");
        ArchRule semHttp = noClasses().that().resideInAPackage(raiz + ".integrations.domain..")
                .should().dependOnClassesThat().resideInAnyPackage("java.net.http..", "jakarta.servlet..",
                        "org.apache.hc..", "org.apache.http..", "okhttp3..", "tools.jackson..",
                        "com.fasterxml.jackson..")
                .as("R14b: o domínio de integrations não conhece HTTP nem JSON")
                .allowEmptyShould(podeFicarVazio(raiz, "integrations"));
        return CompositeArchRule.of(fronteira).and(semHttp).as("R14: fronteira do conector");
    }

    /** O id do adaptador a que a classe pertence, ou nulo se é de fora ou da peça comum {@code http}. */
    private static String adaptador(JavaClass c, String agregador) {
        if (!c.getPackageName().startsWith(agregador)) {
            return null;
        }
        String id = c.getPackageName().substring(agregador.length()).split("\\.")[0];
        return id.equals("http") ? null : id;
    }

    private static boolean permitidaAoAdaptador(JavaClass alvo, String raiz) {
        String pacote = alvo.getPackageName() + ".";
        return pacote.startsWith(raiz + ".integrations.domain.")
                || pacote.startsWith(raiz + ".integrations.infrastructure.aggregator.http.")
                || pacote.startsWith(raiz + ".shared.");
    }

    // ---- util -----------------------------------------------------------------------------------------------

    private static ArchCondition<JavaClass> chamar(String descricao, Predicate<JavaMethodCall> proibida) {
        return new ArchCondition<>("não chamar " + descricao) {
            @Override
            public void check(JavaClass classe, ConditionEvents eventos) {
                for (JavaMethodCall chamada : classe.getMethodCallsFromSelf()) {
                    if (proibida.test(chamada)) {
                        eventos.add(SimpleConditionEvent.violated(chamada, chamada.getDescription()));
                    }
                }
            }
        };
    }

}
