import java.util.Scanner;
import java.io.File;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        
        while (true) {
            System.out.print("$ ");
            
            String command = scanner.nextLine();
            
            if (command.equals("exit")) {
                System.exit(0);
            } else if (command.startsWith("echo ")) {
                String arguments = command.substring(5);
                System.out.println(arguments);
            } else if (command.startsWith("type ")) {
                String argument = command.substring(5);
                if (isBuiltin(argument)) {
                    System.out.println(argument + " is a shell builtin");
                } else {
                    String path = findCommandInPath(argument);
                    if (path != null) {
                        System.out.println(argument + " is " + path);
                    } else {
                        System.out.println(argument + ": not found");
                    }
                }
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
    
    static boolean isBuiltin(String cmd) {
        return cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type");
    }
    
    static String findCommandInPath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        
        String[] directories = pathEnv.split(File.pathSeparator);
        
        for (String dir : directories) {
            File file = new File(dir, command);
            if (file.exists() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }
        
        return null;
    }
}
