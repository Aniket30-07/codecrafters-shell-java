import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        
        while (true) {
            System.out.print("$ ");
            
            String command = scanner.nextLine();
            
            if (command.equals("exit")) {
                System.exit(0);
            }
            
            System.out.println(command + ": command not found");
        }
    }
}
