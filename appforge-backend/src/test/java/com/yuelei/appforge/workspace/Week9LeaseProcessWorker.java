package com.yuelei.appforge.workspace;

import com.yuelei.appforge.core.AiCodeGeneratorFacade;
import com.yuelei.appforge.model.enums.CodeGenTypeEnum;
import com.yuelei.appforge.workspace.error.GenerationErrorService;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import java.nio.file.Path;
import java.time.Duration;

/** A real child JVM running the production lease/commit code against an isolated H2 TCP database.
 * The model stream is controlled; this is not MySQL or real-provider acceptance. */
public final class Week9LeaseProcessWorker {
    public static void main(String[] args) {
        var ds = new JdbcDataSource();
        ds.setURL(args[0]);
        var jdbc = new JdbcTemplate(ds);
        var files = new AppFileStore();
        ReflectionTestUtils.setField(files, "configuredRoot", Path.of(args[1]).toString());
        var workspace = new AppWorkspaceService();
        ReflectionTestUtils.setField(workspace, "jdbcTemplate", jdbc);
        ReflectionTestUtils.setField(workspace, "fileStore", files);
        ReflectionTestUtils.setField(workspace, "transactionTemplate",
                new TransactionTemplate(new DataSourceTransactionManager(ds)));
        long appId = Long.parseLong(args[2]);
        Flux<String> source = "complete".equals(args[3])
                ? Flux.just("```html\n<h1>recovered</h1>\n```\n```css\nbody{}\n```\n```js\nconsole.log(1)\n```")
                : Flux.never();
        var generator = new AiCodeGeneratorFacade() {
            @Override public Flux<String> generateCodeStream(String request, String memory,
                    CodeGenTypeEnum type, Long id, long messageId) { return source; }
        };
        var errors = new GenerationErrorService();
        ReflectionTestUtils.setField(errors, "jdbcTemplate", jdbc);
        var service = new AppGenerationService();
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbc);
        ReflectionTestUtils.setField(service, "workspace", workspace);
        ReflectionTestUtils.setField(service, "generator", generator);
        ReflectionTestUtils.setField(service, "generationErrors", errors);
        ReflectionTestUtils.setField(service, "leaseSeconds", 3L);
        service.recoverInterrupted();
        try {
            service.generate(workspace.requireApp(appId), "process acceptance",
                            () -> System.out.println("LEASE_STARTED mode=" + args[3]))
                    .blockLast(Duration.ofSeconds(25));
            System.out.println("PROCESS_COMPLETE");
        } catch (AppGenerationService.GenerationStoppedException cancelled) {
            System.out.println("CANCELLED");
        }
    }
}
