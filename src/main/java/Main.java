import java.util.Scanner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.io.File;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.ByteArrayOutputStream;

class Job {
    int jobNumber;
    long pid;
    String command;
    Process process;
}

public class Main {
    static List<Job> jobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        String currentDirectory = System.getProperty("user.dir");
        
        while (true) {
            reapCompletedJobs(true);
            System.out.print("$ ");
            
            String command = scanner.nextLine();
            if (command.contains("|")) {
                String[] stages = command.split("\\|");
                List<List<String>> pipelineCommands = new ArrayList<>();
                boolean anyBuiltin = false;
                for (String s : stages) {
                    List<String> p = parseCommand(s.trim());
                    pipelineCommands.add(p);
                    if (!p.isEmpty() && isBuiltin(p.get(0))) anyBuiltin = true;
                }

                // If any builtin present, keep using the two-stage builtin-aware logic
                if (anyBuiltin) {
                    if (pipelineCommands.size() == 2) {
                        List<String> leftParts = pipelineCommands.get(0);
                        List<String> rightParts = pipelineCommands.get(1);
                        boolean leftIsBuiltin = !leftParts.isEmpty() && isBuiltin(leftParts.get(0));
                        boolean rightIsBuiltin = !rightParts.isEmpty() && isBuiltin(rightParts.get(0));
                        if (leftIsBuiltin && rightIsBuiltin) {
                            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                            executeBuiltin(leftParts, buffer);
                            executeBuiltin(rightParts, System.out);
                            continue;
                        }
                        if (leftIsBuiltin && !rightIsBuiltin) {
                            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                            executeBuiltin(leftParts, buffer);
                            ProcessBuilder rightPB = new ProcessBuilder(rightParts);
                            rightPB.redirectError(ProcessBuilder.Redirect.INHERIT);
                            Process rightProcess = rightPB.start();
                            try (OutputStream rightInput = rightProcess.getOutputStream()) {
                                rightInput.write(buffer.toByteArray());
                            }
                            java.io.InputStream rightOutput = rightProcess.getInputStream();
                            byte[] outBuffer = new byte[4096];
                            int n;
                            while ((n = rightOutput.read(outBuffer)) != -1) {
                                System.out.write(outBuffer, 0, n);
                                System.out.flush();
                            }
                            try {
                                rightOutput.close();
                            } catch (Exception ignored) {
                            }
                            rightProcess.waitFor();
                            continue;
                        }
                        if (!leftIsBuiltin && rightIsBuiltin) {
                            ProcessBuilder leftPB = new ProcessBuilder(leftParts);
                            leftPB.redirectError(ProcessBuilder.Redirect.INHERIT);
                            Process leftProcess = leftPB.start();
                            java.io.InputStream leftOutput = leftProcess.getInputStream();
                            byte[] discardBuffer = new byte[4096];
                            while (leftOutput.read(discardBuffer) != -1) {
                                // discard left stdout
                            }
                            try {
                                leftOutput.close();
                            } catch (Exception ignored) {
                            }
                            executeBuiltin(rightParts, System.out);
                            leftProcess.waitFor();
                            continue;
                        }
                    }
                    // Builtins in multi-stage pipelines not supported in this stage
                    System.out.println("pipeline with builtins not supported");
                    continue;
                }

                // All-external pipeline: build ProcessBuilders
                List<ProcessBuilder> builders = new ArrayList<>();
                for (List<String> pc : pipelineCommands) {
                    builders.add(new ProcessBuilder(pc));
                }

                // redirect stderr for all builders
                for (ProcessBuilder b : builders) b.redirectError(ProcessBuilder.Redirect.INHERIT);

                // start all processes
                List<Process> processes = new ArrayList<>();
                for (ProcessBuilder b : builders) {
                    processes.add(b.start());
                }

                // connect adjacent processes with copy threads
                List<Thread> pipeThreads = new ArrayList<>();
                for (int i = 0; i < processes.size() - 1; i++) {
                    final Process src = processes.get(i);
                    final Process dst = processes.get(i + 1);
                    Thread t = new Thread(() -> {
                        byte[] buf = new byte[4096];
                        int r;
                        try (java.io.InputStream in = src.getInputStream(); java.io.OutputStream out = dst.getOutputStream()) {
                            while ((r = in.read(buf)) != -1) {
                                out.write(buf, 0, r);
                                out.flush();
                            }
                        } catch (Exception e) {
                            // ignore expected stream errors
                        }
                    });
                    t.start();
                    pipeThreads.add(t);
                }

                // print last process output to terminal
                Process last = processes.get(processes.size() - 1);
                try (java.io.InputStream lastOut = last.getInputStream()) {
                    byte[] outBuf = new byte[4096];
                    int rn;
                    while ((rn = lastOut.read(outBuf)) != -1) {
                        System.out.write(outBuf, 0, rn);
                        System.out.flush();
                    }
                } catch (Exception ignored) {
                }

                // wait for threads
                for (Thread t : pipeThreads) {
                    try { t.join(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }

                // wait for processes
                for (Process p : processes) {
                    try { p.waitFor(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
                continue;
            }
            List<String> parts = parseCommand(command);
            boolean background = false;
            if (!parts.isEmpty() && parts.get(parts.size() - 1).equals("&")) {
                background = true;
                parts.remove(parts.size() - 1);
            }
            
            // Check for output and error redirection
            String outputFile = null;
            String errorFile = null;
            boolean appendOutput = false;
            boolean appendError = false;
            int redirectIndex = -1;
            for (int i = 0; i < parts.size(); i++) {
                String token = parts.get(i);
                if (token.equals(">") || token.equals("1>")) {
                    redirectIndex = i;
                    if (redirectIndex + 1 < parts.size()) {
                        outputFile = parts.get(redirectIndex + 1);
                        appendOutput = false;
                        parts.remove(redirectIndex + 1);  // Remove filename
                        parts.remove(redirectIndex);      // Remove operator
                    }
                    break;
                } else if (token.equals(">>") || token.equals("1>>")) {
                    redirectIndex = i;
                    if (redirectIndex + 1 < parts.size()) {
                        outputFile = parts.get(redirectIndex + 1);
                        appendOutput = true;
                        parts.remove(redirectIndex + 1);  // Remove filename
                        parts.remove(redirectIndex);      // Remove operator
                    }
                    break;
                } else if (token.equals("2>")) {
                    redirectIndex = i;
                    if (redirectIndex + 1 < parts.size()) {
                        errorFile = parts.get(redirectIndex + 1);
                        appendError = false;
                        parts.remove(redirectIndex + 1);  // Remove filename
                        parts.remove(redirectIndex);      // Remove operator
                    }
                    break;
                } else if (token.equals("2>>")) {
                    redirectIndex = i;
                    if (redirectIndex + 1 < parts.size()) {
                        errorFile = parts.get(redirectIndex + 1);
                        appendError = true;
                        parts.remove(redirectIndex + 1);  // Remove filename
                        parts.remove(redirectIndex);      // Remove operator
                    }
                    break;
                }
            }
            
            if (errorFile != null && !parts.isEmpty()) {
                String builtinName = parts.get(0);
                if (builtinName.equals("echo") || builtinName.equals("type") || builtinName.equals("pwd") || builtinName.equals("cd")) {
                    new java.io.FileWriter(errorFile, appendError).close();
                }
            }
            
            if (command.equals("exit")) {
                System.exit(0);
            } else if (!parts.isEmpty() && parts.get(0).equals("echo")) {
                StringBuilder out = new StringBuilder();
                for (int i = 1; i < parts.size(); i++) {
                    if (i > 1) out.append(' ');
                    out.append(parts.get(i));
                }
                writeOutput(out.toString(), outputFile, appendOutput);
            } else if (command.startsWith("type ")) {
                String argument = command.substring(5);
                String result;
                if (isBuiltin(argument)) {
                    result = argument + " is a shell builtin";
                } else {
                    String path = findCommandInPath(argument);
                    if (path != null) {
                        result = argument + " is " + path;
                    } else {
                        result = argument + ": not found";
                    }
                }
                writeOutput(result, outputFile, appendOutput);
            } else if (command.equals("pwd")) {
                writeOutput(currentDirectory, outputFile, appendOutput);
            } else if (!parts.isEmpty() && parts.get(0).equals("jobs")) {
                StringBuilder jobsOutput = new StringBuilder();
                List<Job> jobsToRemove = new ArrayList<>();
                for (int i = 0; i < jobs.size(); i++) {
                    Job job = jobs.get(i);
                    String marker;
                    if (i == jobs.size() - 1) {
                        marker = "+";
                    } else if (i == jobs.size() - 2) {
                        marker = "-";
                    } else {
                        marker = " ";
                    }
                    String status;
                    String displayCommand = job.command;
                    if (job.process.isAlive()) {
                        status = String.format("%-24s", "Running");
                    } else {
                        status = String.format("%-24s", "Done");
                        if (displayCommand.endsWith(" &")) {
                            displayCommand = displayCommand.substring(0, displayCommand.length() - 2);
                        }
                        jobsToRemove.add(job);
                    }
                    jobsOutput.append("[").append(job.jobNumber).append("]").append(marker);
                    jobsOutput.append("  ");
                    jobsOutput.append(status).append(displayCommand).append("\n");
                }
                jobs.removeAll(jobsToRemove);
                String output = jobsOutput.toString().trim();
                if (!output.isEmpty()) {
                    writeOutput(output, outputFile, appendOutput);
                }
            } else if (command.startsWith("cd")) {
                String arg = "";
                if (command.length() > 2 && command.charAt(2) == ' ') {
                    arg = command.substring(3);
                } else if (command.length() > 2) {
                    arg = command.substring(3);
                }
                    // Handle ~, absolute and relative paths
                    if (!arg.isEmpty()) {
                        File dir;
                        if (arg.equals("~")) {
                            String home = System.getenv("HOME");
                            if (home == null) {
                                home = System.getProperty("user.home");
                            }
                            dir = new File(home);
                        } else if (arg.startsWith("/")) {
                            dir = new File(arg);
                        } else {
                            dir = new File(currentDirectory, arg);
                        }
                        if (dir.exists() && dir.isDirectory()) {
                        try {
                            String canonical = dir.getCanonicalPath();
                            currentDirectory = canonical;
                        } catch (Exception e) {
                            // If canonicalization fails, don't change directory
                        }
                    } else {
                        System.out.println("cd: " + arg + ": No such file or directory");
                    }
                }
            } else {
                executeExternalCommand(parts, outputFile, errorFile, appendOutput, appendError, background, command);
            }
        }
    }
    
    static boolean isBuiltin(String cmd) {
        return cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type") || cmd.equals("pwd") || cmd.equals("cd") || cmd.equals("jobs");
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

    static int getNextJobNumber() {
        if (jobs.isEmpty()) {
            return 1;
        }
        int maxJobNumber = 0;
        for (Job job : jobs) {
            if (job.jobNumber > maxJobNumber) {
                maxJobNumber = job.jobNumber;
            }
        }
        return maxJobNumber + 1;
    }

    static void reapCompletedJobs(boolean printDone) {
        List<Job> jobsToRemove = new ArrayList<>();
        int lastIndex = jobs.size() - 1;
        int secondLastIndex = jobs.size() - 2;
        for (int i = 0; i < jobs.size(); i++) {
            Job job = jobs.get(i);
            if (!job.process.isAlive()) {
                if (printDone) {
                    String marker;
                    if (i == lastIndex) {
                        marker = "+";
                    } else if (i == secondLastIndex) {
                        marker = "-";
                    } else {
                        marker = " ";
                    }
                    String displayCommand = job.command;
                    if (displayCommand.endsWith(" &")) {
                        displayCommand = displayCommand.substring(0, displayCommand.length() - 2);
                    }
                    String status = String.format("%-24s", "Done");
                    System.out.println("[" + job.jobNumber + "]" + marker + "  " + status + displayCommand);
                }
                jobsToRemove.add(job);
            }
        }
        jobs.removeAll(jobsToRemove);
    }
    
    static void executeExternalCommand(List<String> parts, String outputFile, String errorFile, boolean appendOutput, boolean appendError, boolean background, String originalCommand) throws Exception {
        if (parts.isEmpty()) return;

        String programName = parts.get(0);

        String fullPath = findCommandInPath(programName);

        if (fullPath == null) {
            System.out.println(programName + ": command not found");
            return;
        }

        ProcessBuilder pb = new ProcessBuilder(parts);
        
        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
        
        if (errorFile != null) {
            if (appendError) {
                pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(errorFile)));
            } else {
                pb.redirectError(ProcessBuilder.Redirect.to(new File(errorFile)));
            }
        } else {
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        }
        
        if (outputFile != null) {
            if (appendOutput) {
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(outputFile)));
            } else {
                pb.redirectOutput(ProcessBuilder.Redirect.to(new File(outputFile)));
            }
        } else {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        Process process = pb.start();
        if (background) {
            Job job = new Job();
            int jobNumber = getNextJobNumber();
            job.jobNumber = jobNumber;
            job.pid = process.pid();
            job.command = originalCommand;
            job.process = process;
            jobs.add(job);
            System.out.println("[" + jobNumber + "] " + process.pid());
            return;
        }
        process.waitFor();
    }

    static void writeOutput(String text, String outputFile, boolean appendOutput) throws Exception {
        if (outputFile == null) {
            System.out.println(text);
            return;
        }

        try (java.io.PrintWriter writer = new java.io.PrintWriter(new java.io.FileWriter(outputFile, appendOutput))) {
            writer.println(text);
        }
    }

    static boolean executeBuiltin(List<String> parts, OutputStream out) {
        if (parts.isEmpty()) {
            return false;
        }
        PrintWriter writer = new PrintWriter(out, true);
        String cmd = parts.get(0);
        if (cmd.equals("echo")) {
            StringBuilder outText = new StringBuilder();
            for (int i = 1; i < parts.size(); i++) {
                if (i > 1) outText.append(' ');
                outText.append(parts.get(i));
            }
            writer.println(outText.toString());
            return true;
        }
        if (cmd.equals("type") && parts.size() > 1) {
            String argument = parts.get(1);
            String result;
            if (isBuiltin(argument)) {
                result = argument + " is a shell builtin";
            } else {
                String path = findCommandInPath(argument);
                if (path != null) {
                    result = argument + " is " + path;
                } else {
                    result = argument + ": not found";
                }
            }
            writer.println(result);
            return true;
        }
        return false;
    }

    static List<String> parseCommand(String command) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);

            // Handle backslash escapes (only outside quotes)
            if (c == '\\' && !inSingleQuotes && !inDoubleQuotes) {
                if (i + 1 < command.length()) {
                    current.append(command.charAt(i + 1));
                    i++;  // Skip the escaped character
                }
                continue;
            }

            // Handle backslash inside double quotes (only escape " and \)
            if (c == '\\' && inDoubleQuotes) {
                if (i + 1 < command.length()) {
                    char next = command.charAt(i + 1);
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;  // Skip the escaped character
                        continue;
                    }
                }
                // Not a special escape sequence, keep the backslash literal
                current.append(c);
                continue;
            }

            if (c == '\'') {
                if (!inDoubleQuotes) {
                    inSingleQuotes = !inSingleQuotes;
                    continue;
                } else {
                    current.append(c);
                    continue;
                }
            }

            if (c == '"') {
                if (!inSingleQuotes) {
                    inDoubleQuotes = !inDoubleQuotes;
                    continue;
                } else {
                    current.append(c);
                    continue;
                }
            }

            if (c == ' ') {
                if (inSingleQuotes || inDoubleQuotes) {
                    current.append(c);
                } else {
                    if (current.length() > 0) {
                        result.add(current.toString());
                        current.setLength(0);
                    }
                }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) {
            result.add(current.toString());
        }

        return result;
    }
}

