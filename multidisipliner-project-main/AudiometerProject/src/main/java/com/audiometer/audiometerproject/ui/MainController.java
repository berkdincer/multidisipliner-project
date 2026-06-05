package com.audiometer.audiometerproject.ui;

import com.audiometer.audiometerproject.algorithm.*;
import com.audiometer.audiometerproject.model.*;
import com.audiometer.audiometerproject.serial.*;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.net.URL;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.ResourceBundle;

/**
 * Main controller for the Audiometer Test System.
 * Coordinates between the UI, serial communication, algorithm, and audiogram rendering.
 *
 * <p>Features:</p>
 * <ul>
 *   <li>Manual mode: Play Tone → Heard/No Response to record thresholds</li>
 *   <li>Auto Test: Hughson-Westlake procedure with automatic frequency progression</li>
 *   <li>Real-time test log with step-by-step procedure output</li>
 *   <li>Save log to file</li>
 * </ul>
 */
public class MainController implements Initializable {

    // ========== FXML Components ==========

    @FXML private Canvas audiogramCanvas;
    @FXML private ComboBox<Integer> frequencyCombo;
    @FXML private Spinner<Integer> dbSpinner;
    @FXML private Button rightEarButton;
    @FXML private Button leftEarButton;
    @FXML private Button heardButton;
    @FXML private Button playSoundButton;
    @FXML private Button clearButton;
    @FXML private Label statusLabel;

    @FXML private Button startAutoTestButton;
    @FXML private Button noResponseButton;
    @FXML private Label algoStateLabel;

    @FXML private TextArea testLogArea;
    @FXML private Button saveLogButton;

    // ========== Internal State ==========

    private AudiogramRenderer audiogramRenderer;
    private SerialCommunicator serialCommunicator;

    private ThresholdData rightEarData;
    private ThresholdData leftEarData;
    private Ear selectedEar = Ear.RIGHT;

    // OOP Integration classes
    private AudiogramSession currentSession;
    private TestAlgorithm testAlgorithm;

    /** Index into the standard frequency list for auto-test progression */
    private int autoTestFreqIndex = 0;

    /** Standard test frequencies in clinical order */
    private static final List<Integer> TEST_FREQUENCIES = List.of(250, 500, 1000, 2000, 4000, 8000);

    // ========== Initialization ==========

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        // Init data models and OOP Session
        rightEarData = new ThresholdData(Ear.RIGHT);
        leftEarData = new ThresholdData(Ear.LEFT);

        // Setup Patient Info (using Builder Pattern as requested by OOP specs)
        PatientInfo patient = new PatientInfo.Builder()
                .firstName("John")
                .lastName("Doe")
                .age(35)
                .notes("Standard checkup")
                .build();

        currentSession = new AudiogramSession(patient);

        // Init UI
        setupFrequencyCombo();
        setupDbSpinner();
        setupAudiogram();
        setupSerial();

        // Init log
        if (testLogArea != null) {
            testLogArea.setText("");
        }

        setStatus("System ready.");
        appendLog("=== Audiometer Test System initialized ===");
        appendLog("Serial port: COM2 | Baud: 9600");
    }

    private void setupFrequencyCombo() {
        Integer[] frequencies = {250, 500, 1000, 2000, 4000, 8000};
        frequencyCombo.setItems(FXCollections.observableArrayList(frequencies));
        frequencyCombo.getSelectionModel().selectFirst();
    }

    private void setupDbSpinner() {
        SpinnerValueFactory<Integer> factory =
                new SpinnerValueFactory.IntegerSpinnerValueFactory(-10, 120, 0, 5);
        dbSpinner.setValueFactory(factory);
    }

    private void setupAudiogram() {
        audiogramRenderer = new AudiogramRenderer(audiogramCanvas);
        redrawAudiogram();
    }

    private void setupSerial() {
        serialCommunicator = new JSerialCommAdapter();

        // Observer pattern: listen for RESPONSE from hardware
        serialCommunicator.setResponseListener(message -> {
            Platform.runLater(() -> {
                appendLog("  << RESPONSE received from hardware");
                handleHeard(null);
            });
        });

        boolean connected = serialCommunicator.connect("COM2", 9600);
        if (connected) {
            setStatus("Connected to COM2.");
            appendLog("Connected to COM2 successfully.");
        } else {
            setStatus("COM2 not available -- running offline.");
            appendLog("COM2 not available -- running in offline mode.");
        }
    }

    // ========== Ear Selection ==========

    @FXML
    void handleRightEar(ActionEvent event) {
        selectedEar = Ear.RIGHT;
        rightEarButton.getStyleClass().setAll("button", "right-ear-active");
        leftEarButton.getStyleClass().setAll("button", "left-ear-inactive");
        setStatus("Selected: " + Ear.RIGHT.getDisplayName());
        appendLog("Ear selected: RIGHT (O)");
    }

    @FXML
    void handleLeftEar(ActionEvent event) {
        selectedEar = Ear.LEFT;
        leftEarButton.getStyleClass().setAll("button", "left-ear-active");
        rightEarButton.getStyleClass().setAll("button", "right-ear-inactive");
        setStatus("Selected: " + Ear.LEFT.getDisplayName());
        appendLog("Ear selected: LEFT (X)");
    }

    // ========== Auto Test (Hughson-Westlake) ==========

    @FXML
    void handleStartAutoTest(ActionEvent event) {
        testAlgorithm = new HughsonWestlake();
        autoTestFreqIndex = 0;

        int startFreq = TEST_FREQUENCIES.get(autoTestFreqIndex);
        frequencyCombo.getSelectionModel().select(Integer.valueOf(startFreq));

        // Initial setup for algo
        int startDb = testAlgorithm.getStartingIntensity(); // usually 30 dB
        dbSpinner.getValueFactory().setValue(startDb);

        String earLabel = selectedEar == Ear.RIGHT ? "Right (R)" : "Left (L)";
        appendLog("");
        appendLog("=== Starting " + earLabel + " ear at " + startFreq + " Hz, " + startDb + " dB ===");

        updateAlgoUI();
        setStatus("Auto Test started. Sending initial tone...");

        // Play the first tone
        handlePlaySound(null);
    }

    private void updateAlgoUI() {
        if (testAlgorithm == null) {
            algoStateLabel.setText("State: IDLE");
            startAutoTestButton.setDisable(false);
        } else {
            TestState state = testAlgorithm.getCurrentState();
            algoStateLabel.setText("State: " + state.name() + " @ " + testAlgorithm.getNextIntensity() + " dB");
            startAutoTestButton.setDisable(true); // Disable while running
        }
    }

    private void checkAlgorithmCompletion() {
        if (testAlgorithm != null) {
            if (testAlgorithm.isThresholdFound()) {
                int thresholdDb = testAlgorithm.getThresholdDb();
                int freq = frequencyCombo.getValue();

                // Record threshold
                saveThreshold(freq, thresholdDb);

                appendLog("  * THRESHOLD: " + thresholdDb + " dB at " + freq + " Hz!");
                setStatus("Threshold FOUND: " + thresholdDb + " dBHL at " + freq + " Hz");

                // Try to advance to the next frequency
                autoTestFreqIndex++;
                if (autoTestFreqIndex < TEST_FREQUENCIES.size()) {
                    // Move to next frequency
                    int nextFreq = TEST_FREQUENCIES.get(autoTestFreqIndex);
                    frequencyCombo.getSelectionModel().select(Integer.valueOf(nextFreq));

                    // Reset algorithm for new frequency
                    testAlgorithm = new HughsonWestlake();
                    int startDb = testAlgorithm.getStartingIntensity();
                    dbSpinner.getValueFactory().setValue(startDb);

                    String earLabel = selectedEar == Ear.RIGHT ? "Right (R)" : "Left (L)";
                    appendLog("");
                    appendLog("=== Starting " + earLabel + " ear at " + nextFreq + " Hz, " + startDb + " dB ===");
                    updateAlgoUI();

                    // Auto-play the first tone for the new frequency
                    handlePlaySound(null);
                } else {
                    // All frequencies done for this ear
                    appendLog("");
                    appendLog("=== All frequencies completed for " + selectedEar.getDisplayName() + " ===");
                    testAlgorithm = null;
                    autoTestFreqIndex = 0;
                    updateAlgoUI();
                    setStatus("Auto Test complete for " + selectedEar.getDisplayName());
                }
            } else {
                // Algo not finished, update UI to show next step and play it
                dbSpinner.getValueFactory().setValue(testAlgorithm.getNextIntensity());
                updateAlgoUI();

                // Automatically play the next sound in the sequence
                handlePlaySound(null);
            }
        }
    }

    // ========== Test Actions ==========

    @FXML
    void handlePlaySound(ActionEvent event) {
        int freq = frequencyCombo.getValue();
        int db = dbSpinner.getValue();

        String command = SerialCommandBuilder.buildToneCommand(freq, db);

        if (serialCommunicator.isConnected()) {
            serialCommunicator.sendCommand(command);
        }

        setStatus("Playing: " + freq + " Hz @ " + db + " dBHL (" + selectedEar.getDisplayName() + ")");
        appendLog("  Playing tone: " + freq + " Hz @ " + db + " dB");
    }

    @FXML
    void handleHeard(ActionEvent event) {
        int freq = frequencyCombo.getValue();
        int db = dbSpinner.getValue();
        Frequency frequency = Frequency.fromValue(freq);

        // Log to session (OOP Requirement)
        TestResult result = new TestResult(frequency, db, selectedEar, true);
        currentSession.addTestResult(result);

        if (testAlgorithm != null) {
            // Feed response to algorithm
            testAlgorithm.recordResponse(true);
            appendLog("  HEARD at " + db + " dB -> down 10");
            setStatus("Patient heard tone. Algorithm calculating next step...");
            checkAlgorithmCompletion();
        } else {
            // Manual mode: just record threshold immediately
            saveThreshold(freq, db);
            appendLog("  HEARD at " + db + " dB (Manual threshold recorded)");
            setStatus("Threshold recorded (Manual): " + freq + " Hz = " + db + " dBHL");
        }
    }

    @FXML
    void handleNoResponse(ActionEvent event) {
        int freq = frequencyCombo.getValue();
        int db = dbSpinner.getValue();
        Frequency frequency = Frequency.fromValue(freq);

        // Log to session (OOP Requirement)
        TestResult result = new TestResult(frequency, db, selectedEar, false);
        currentSession.addTestResult(result);

        if (testAlgorithm != null) {
            // Feed response to algorithm
            testAlgorithm.recordResponse(false);
            appendLog("  NO RESPONSE at " + db + " dB -> up 5");
            setStatus("No response. Algorithm calculating next step...");
            checkAlgorithmCompletion();
        } else {
            appendLog("  NO RESPONSE at " + db + " dB");
            setStatus("No response at " + db + " dBHL.");
        }
    }

    @FXML
    void handleClear(ActionEvent event) {
        rightEarData.clear();
        leftEarData.clear();
        currentSession = new AudiogramSession(currentSession.getPatient()); // reset session
        testAlgorithm = null;
        autoTestFreqIndex = 0;
        updateAlgoUI();
        redrawAudiogram();
        appendLog("");
        appendLog("=== Audiogram cleared ===");
        setStatus("Audiogram cleared.");
    }

    @FXML
    void handleSaveLog(ActionEvent event) {
        if (testLogArea == null || testLogArea.getText().isEmpty()) {
            setStatus("No log data to save.");
            return;
        }

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Save Test Log");
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Text Files", "*.txt")
        );

        // Default filename with timestamp
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss"));
        fileChooser.setInitialFileName("audiogram_log_" + timestamp + ".txt");

        File file = fileChooser.showSaveDialog(testLogArea.getScene().getWindow());
        if (file != null) {
            try (FileWriter writer = new FileWriter(file)) {
                writer.write("Audiometer Test System - Test Log\n");
                writer.write("Date: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) + "\n");
                writer.write("Patient: " + currentSession.getPatient().getFullName() + "\n");
                writer.write("Session Duration: " + currentSession.getSessionDuration().toMinutes() + " minutes\n");
                writer.write("Progress: " + currentSession.getProgressSummary() + "\n");
                writer.write("=".repeat(60) + "\n\n");
                writer.write(testLogArea.getText());

                // Also write threshold summary
                writer.write("\n\n" + "=".repeat(60) + "\n");
                writer.write("THRESHOLD SUMMARY\n");
                writer.write("=".repeat(60) + "\n");
                writer.write(rightEarData.toString());
                writer.write("\n");
                writer.write(leftEarData.toString());

                setStatus("Log saved: " + file.getName());
                appendLog("Log saved to: " + file.getAbsolutePath());
            } catch (IOException e) {
                setStatus("Error saving log: " + e.getMessage());
                appendLog("ERROR: Failed to save log - " + e.getMessage());
            }
        }
    }

    // ========== Helpers ==========

    private void saveThreshold(int freq, int db) {
        Frequency frequency = Frequency.fromValue(freq);
        if (selectedEar == Ear.RIGHT) {
            rightEarData.addThreshold(frequency, db);
        } else {
            leftEarData.addThreshold(frequency, db);
        }
        redrawAudiogram();
    }

    private void redrawAudiogram() {
        audiogramRenderer.draw(rightEarData, leftEarData);
    }

    private void setStatus(String message) {
        if (statusLabel != null) {
            statusLabel.setText(message);
        }
    }

    /**
     * Appends a timestamped message to the test log area.
     * Auto-scrolls to the bottom.
     *
     * @param message the log message to append
     */
    private void appendLog(String message) {
        if (testLogArea != null) {
            if (!testLogArea.getText().isEmpty() && !message.isEmpty()) {
                testLogArea.appendText("\n");
            }
            testLogArea.appendText(message);
            testLogArea.setScrollTop(Double.MAX_VALUE);
        }
    }
}
