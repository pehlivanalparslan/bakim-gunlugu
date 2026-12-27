package org.bakimgunlugu;

import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals(DiaryCopy.COMMAND)) System.exit(DiaryCopy.run(Arrays.copyOfRange(args, 1, args.length)));
        if (args.length > 0 && args[0].equals(DiaryMove.COMMAND)) System.exit(DiaryMove.run(Arrays.copyOfRange(args, 1, args.length)));
        SpringApplication.run(Application.class, args);
    }
}
