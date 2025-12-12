package com.example;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
public class PrimaryController {

    @FXML private TextArea forbiddenWordsArea;
    @FXML private TextField folderPathField;
    @FXML private TextField outputFolderField;
    @FXML private Button loadWordsButton;
    @FXML private Button selectFolderButton;
    @FXML private Button selectOutputButton;
    @FXML private Button startButton;
    @FXML private Button pauseButton;
    @FXML private Button stopButton;
    @FXML private ProgressBar overallProgress;
    @FXML private ProgressBar currentFileProgress;
    @FXML private Label statusLabel;
    @FXML private TextArea resultsArea;
    @FXML private Label filesProcessedLabel;

    private Set<String> forbiddenWords = new HashSet<>();
    private File selectedFolder;
    private File outputFolder;
    private ExecutorService executorService;
    private final AtomicBoolean isPaused = new AtomicBoolean(false);
    private final AtomicBoolean isStopped = new AtomicBoolean(false);
    private final AtomicInteger filesProcessed = new AtomicInteger(0);
    private final Map<String, Integer> wordCount = new ConcurrentHashMap<>();
    private final List<FileReport> fileReports = Collections.synchronizedList(new ArrayList<>());
    private int totalFiles = 0;

    @FXML
    public void initialize() {
        pauseButton.setDisable(true);
        stopButton.setDisable(true);
    }

    @FXML
    private void loadForbiddenWords() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Forbidden Words File");
        fileChooser.getExtensionFilters().add(
            new FileChooser.ExtensionFilter("Text Files", "*.txt")
        );
        File file = fileChooser.showOpenDialog(loadWordsButton.getScene().getWindow());
        
        if (file != null) {
            try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                StringBuilder content = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    content.append(line).append("\n");
                }
                forbiddenWordsArea.setText(content.toString());
                updateStatus("Forbidden words loaded from file");
            } catch (IOException e) {
                showAlert("Error", "Failed to load forbidden words: " + e.getMessage());
            }
        }
    }

    @FXML
    private void selectFolder() {
        DirectoryChooser dirChooser = new DirectoryChooser();
        dirChooser.setTitle("Select Folder to Search");
        selectedFolder = dirChooser.showDialog(selectFolderButton.getScene().getWindow());
        
        if (selectedFolder != null) {
            folderPathField.setText(selectedFolder.getAbsolutePath());
            updateStatus("Folder selected: " + selectedFolder.getName());
        }
    }

    @FXML
    private void selectOutputFolder() {
        DirectoryChooser dirChooser = new DirectoryChooser();
        dirChooser.setTitle("Select Output Folder");
        outputFolder = dirChooser.showDialog(selectOutputButton.getScene().getWindow());
        
        if (outputFolder != null) {
            outputFolderField.setText(outputFolder.getAbsolutePath());
            updateStatus("Output folder selected: " + outputFolder.getName());
        }
    }

    @FXML
    private void startProcessing() {
        // Validate inputs
        if (forbiddenWordsArea.getText().trim().isEmpty()) {
            showAlert("Error", "Please enter or load forbidden words");
            return;
        }
        if (selectedFolder == null) {
            showAlert("Error", "Please select a folder to search");
            return;
        }
        if (outputFolder == null) {
            showAlert("Error", "Please select an output folder");
            return;
        }

        // Parse forbidden words
        forbiddenWords.clear();
        String[] words = forbiddenWordsArea.getText().split("\\s+");
        for (String word : words) {
            if (!word.trim().isEmpty()) {
                forbiddenWords.add(word.trim().toLowerCase());
            }
        }

        if (forbiddenWords.isEmpty()) {
            showAlert("Error", "No valid forbidden words found");
            return;
        }

        // Reset state
        filesProcessed.set(0);
        wordCount.clear();
        fileReports.clear();
        isPaused.set(false);
        isStopped.set(false);
        resultsArea.clear();
        overallProgress.setProgress(0);
        currentFileProgress.setProgress(0);

        // Disable/Enable buttons
        startButton.setDisable(true);
        pauseButton.setDisable(false);
        stopButton.setDisable(false);
        loadWordsButton.setDisable(true);
        selectFolderButton.setDisable(true);
        selectOutputButton.setDisable(true);

        // Start processing in background
        new Thread(() -> {
            try {
                processFiles();
            } catch (Exception e) {
                Platform.runLater(() -> {
                    showAlert("Error", "Processing failed: " + e.getMessage());
                    resetButtons();
                });
            }
        }).start();
    }

    @FXML
    private void pauseProcessing() {
        if (isPaused.get()) {
            isPaused.set(false);
            pauseButton.setText("Pause");
            updateStatus("Processing resumed");
        } else {
            isPaused.set(true);
            pauseButton.setText("Resume");
            updateStatus("Processing paused");
        }
    }

    @FXML
    private void stopProcessing() {
        isStopped.set(true);
        if (executorService != null) {
            executorService.shutdownNow();
        }
        updateStatus("Processing stopped");
        resetButtons();
    }

    private void processFiles() throws IOException {
        updateStatus("Scanning files...");
        
        // Get all files
        List<File> filesToProcess = new ArrayList<>();
        collectFiles(selectedFolder, filesToProcess);
        totalFiles = filesToProcess.size();

        if (totalFiles == 0) {
            Platform.runLater(() -> {
                showAlert("Info", "No files found in selected folder");
                resetButtons();
            });
            return;
        }

        updateStatus("Found " + totalFiles + " files. Starting processing...");

        // Create thread pool (using 3 threads as suggested in task description)
        executorService = Executors.newFixedThreadPool(3);
        List<Future<?>> futures = new ArrayList<>();

        for (File file : filesToProcess) {
            if (isStopped.get()) break;
            
            Future<?> future = executorService.submit(() -> processFile(file));
            futures.add(future);
        }

        // Wait for all tasks to complete
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException | ExecutionException e) {
                if (!isStopped.get()) {
                    e.printStackTrace();
                }
            }
        }

        executorService.shutdown();

        if (!isStopped.get()) {
            generateReport();
            Platform.runLater(() -> {
                updateStatus("Processing completed!");
                showAlert("Success", "Processing completed successfully!\nReport saved to: " + 
                         new File(outputFolder, "report.txt").getAbsolutePath());
            });
        }

        Platform.runLater(this::resetButtons);
    }

    private void collectFiles(File directory, List<File> fileList) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    collectFiles(file, fileList);
                } else if (file.isFile()) {
                    fileList.add(file);
                }
            }
        }
    }

    private void processFile(File file) {
        // Wait if paused
        while (isPaused.get() && !isStopped.get()) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
        }

        if (isStopped.get()) return;

        try {
            String content = new String(Files.readAllBytes(file.toPath()));
            String originalContent = content;
            int replacements = 0;
            Map<String, Integer> fileWordCount = new HashMap<>();

            // Search and replace forbidden words
            for (String word : forbiddenWords) {
                int count = 0;
                String regex = "(?i)\\b" + Pattern.quote(word) + "\\b";
                java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(regex).matcher(content);
                
                while (matcher.find()) {
                    count++;
                }
                
                if (count > 0) {
                    content = content.replaceAll(regex, "*******");
                    replacements += count;
                    fileWordCount.put(word, count);
                    
                    // Update global word count
                    wordCount.merge(word, count, Integer::sum);
                }
            }

            // If file contains forbidden words, copy it
            if (replacements > 0) {
                // Create relative path structure in output folder
                String relativePath = selectedFolder.toPath().relativize(file.toPath()).toString();
                File outputFile = new File(outputFolder, relativePath);
                outputFile.getParentFile().mkdirs();

                // Save modified file
                Files.write(outputFile.toPath(), content.getBytes());

                // Record in report
                FileReport report = new FileReport(
                    file.getAbsolutePath(),
                    outputFile.getAbsolutePath(),
                    file.length(),
                    replacements,
                    fileWordCount
                );
                fileReports.add(report);
            }

            // Update progress
            int processed = filesProcessed.incrementAndGet();
            Platform.runLater(() -> {
                double progress = (double) processed / totalFiles;
                overallProgress.setProgress(progress);
                filesProcessedLabel.setText("Files processed: " + processed + " / " + totalFiles);
                updateStatus("Processing: " + file.getName() + " (" + processed + "/" + totalFiles + ")");
            });

        } catch (IOException e) {
            System.err.println("Error processing file " + file.getName() + ": " + e.getMessage());
        }
    }

    private void generateReport() throws IOException {
        File reportFile = new File(outputFolder, "report.txt");
        
        try (PrintWriter writer = new PrintWriter(new FileWriter(reportFile))) {
            writer.println("FORBIDDEN WORDS REPLACEMENT REPORT");
            writer.println("==================================");
            writer.println();
            writer.println("Date: " + new Date());
            writer.println("Source Folder: " + selectedFolder.getAbsolutePath());
            writer.println("Output Folder: " + outputFolder.getAbsolutePath());
            writer.println("Total Files Scanned: " + totalFiles);
            writer.println("Files with Forbidden Words: " + fileReports.size());
            writer.println();
            
            writer.println("FILES CONTAINING FORBIDDEN WORDS:");
            writer.println("---------------------------------");
            for (FileReport report : fileReports) {
                writer.println();
                writer.println("Original File: " + report.originalPath);
                writer.println("Modified File: " + report.outputPath);
                writer.println("File Size: " + report.fileSize + " bytes");
                writer.println("Total Replacements: " + report.replacements);
                writer.println("Words found:");
                report.wordsFound.forEach((word, count) -> 
                    writer.println("  - " + word + ": " + count + " occurrence(s)")
                );
            }
            
            writer.println();
            writer.println("TOP 10 MOST POPULAR FORBIDDEN WORDS:");
            writer.println("------------------------------------");
            
            List<Map.Entry<String, Integer>> sortedWords = new ArrayList<>(wordCount.entrySet());
            sortedWords.sort((a, b) -> b.getValue().compareTo(a.getValue()));
            
            int count = 0;
            for (Map.Entry<String, Integer> entry : sortedWords) {
                if (count++ >= 10) break;
                writer.println((count) + ". " + entry.getKey() + ": " + entry.getValue() + " occurrences");
            }
        }

        // Display summary in UI
        Platform.runLater(() -> {
            StringBuilder summary = new StringBuilder();
            summary.append("Processing Complete!\n\n");
            summary.append("Files Scanned: ").append(totalFiles).append("\n");
            summary.append("Files Modified: ").append(fileReports.size()).append("\n");
            summary.append("Total Replacements: ").append(
                fileReports.stream().mapToInt(r -> r.replacements).sum()
            ).append("\n\n");
            
            summary.append("Top 10 Forbidden Words:\n");
            List<Map.Entry<String, Integer>> sortedWords = new ArrayList<>(wordCount.entrySet());
            sortedWords.sort((a, b) -> b.getValue().compareTo(a.getValue()));
            
            int count = 0;
            for (Map.Entry<String, Integer> entry : sortedWords) {
                if (count++ >= 10) break;
                summary.append(count).append(". ").append(entry.getKey())
                       .append(": ").append(entry.getValue()).append("\n");
            }
            
            resultsArea.setText(summary.toString());
        });
    }

    private void updateStatus(String message) {
        Platform.runLater(() -> statusLabel.setText(message));
    }

    private void resetButtons() {
        startButton.setDisable(false);
        pauseButton.setDisable(true);
        pauseButton.setText("Pause");
        stopButton.setDisable(true);
        loadWordsButton.setDisable(false);
        selectFolderButton.setDisable(false);
        selectOutputButton.setDisable(false);
    }

    private void showAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    // Helper class to store file report information
    private static class FileReport {
        String originalPath;
        String outputPath;
        long fileSize;
        int replacements;
        Map<String, Integer> wordsFound;

        FileReport(String originalPath, String outputPath, long fileSize, 
                   int replacements, Map<String, Integer> wordsFound) {
            this.originalPath = originalPath;
            this.outputPath = outputPath;
            this.fileSize = fileSize;
            this.replacements = replacements;
            this.wordsFound = wordsFound;
        }
    }
}