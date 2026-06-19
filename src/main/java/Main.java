import java.util.Scanner;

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
                if (argument.equals("echo") || argument.equals("exit") || argument.equals("type")) {
                    System.out.println(argument + " is a shell builtin");
                } else {
                    System.out.println(argument + ": not found");
                }
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
}
