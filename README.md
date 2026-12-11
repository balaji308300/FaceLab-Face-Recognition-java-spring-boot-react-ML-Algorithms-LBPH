# FaceLab — Real-Time Face Recognition

FaceLab is a standalone face recognition demo with a React frontend and a Java Spring Boot API. It captures camera frames, detects and crops faces, saves labeled samples in MySQL, trains an OpenCV LBPH recognizer, and draws a box and predicted name over the live preview.

## Project layout

```text
face/
├── backend/       Spring Boot REST API and OpenCV recognition engine
├── frontend/      React + Vite camera interface
└── docker-compose.yml  Local MySQL database
```

## Requirements

- Java 17
- Node.js 20+
- Docker Desktop (or a local MySQL 8 instance)
- Windows x64 for the OpenCV native dependencies currently configured in the backend

## Run locally

1. Start MySQL from this folder:

   ```powershell
   docker compose up -d mysql
   ```

2. Start the backend in another terminal:

   ```powershell
   cd backend
   .\mvnw.cmd spring-boot:run
   ```

3. Start the frontend in a third terminal:

   ```powershell
   cd frontend
   npm install
   npm run dev
   ```

4. Open `http://localhost:5173`, allow camera access, and enroll 4–5 different people. Click **Capture 25 & save** once per person; the app collects 25 frames over about five seconds and saves at least 20 detected face crops. Open **View images** in the dataset to inspect the saved samples. Then select **Train / update model** and enable live prediction. Two people is the technical minimum for training.

The backend API runs at `http://localhost:8080`. The frontend camera preview requires a secure browser context; `localhost` is supported by modern browsers.

## Workflow

1. Start the camera and enter a person's display name. You can either click **Capture 25 & save** or select 20–25 consented images.
2. The browser samples 25 camera frames or prepares the selected images; the backend detects and crops faces, and saves the batch only if at least 20 images contain a detected face.
3. Use **View images** in the dataset to inspect each saved face crop. Enroll a second person the same way.
4. Train the LBPH model. Adding or deleting samples invalidates the previously trained model, so train again after dataset changes.
5. Start live prediction. The page sends frames to the backend and shows a bounding box with the predicted name, `Unknown`, or the current model status.

## Five-person model test

The automated model test creates **five synthetic test identities with 20 image samples each** in the isolated in-memory H2 test database. It trains the real OpenCV LBPH engine, checks that each of five held-out synthetic images predicts its matching label, and verifies that the samples are returned by the image-gallery API. These generated images are test patterns, not real people, and are not written to the running MySQL database.

Run the test from the backend folder:

```powershell
.\mvnw.cmd -Dtest=FaceApiSmokeTest#trainingAndPredictionSupportFivePeopleWithTwentySamplesEach test
```

For a real camera test, enroll five consenting people separately using **Capture 25 & save**. Confirm that each entry shows at least 20 samples, then train once after all five have been enrolled and test one face at a time with live prediction. Inspect actual MySQL row counts with:

```sql
SELECT p.id, p.name, COUNT(s.id) AS sample_count
FROM people p
LEFT JOIN face_samples s ON s.person_id = p.id
GROUP BY p.id, p.name
ORDER BY p.id;
```

## API endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/people` | List enrolled people and sample counts |
| `GET` | `/api/people/{id}/samples` | Return the saved face crops for a person |
| `POST` | `/api/faces/enroll/batch` | Detect, crop, and save 20–30 labeled face samples |
| `POST` | `/api/faces/enroll` | Detect, crop, and save one labeled face sample |
| `POST` | `/api/faces/recognize` | Detect a face and return its predicted label and box |
| `POST` | `/api/model/train` | Train or update the LBPH model |
| `GET` | `/api/model/status` | Check whether a model is available |
| `DELETE` | `/api/people/{id}` | Delete a person and their stored samples |

## Privacy and limitations

This is a local learning/demo application, not an identity or access-control guarantee. LBPH returns a similarity distance, not proof of identity, and this demo does not perform liveness detection. Use consented sample images, restrict access to the database, and avoid using the demo for consequential decisions.
