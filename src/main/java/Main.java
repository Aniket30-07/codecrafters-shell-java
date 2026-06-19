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
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
}
