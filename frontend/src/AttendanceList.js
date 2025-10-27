import React, { useEffect, useState } from "react";
import axios from "axios";
import "./AttendanceList.css";

const AttendanceList = () => {
  const [records, setRecords] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  useEffect(() => {
    const fetchAttendance = async () => {
      try {
        const baseUrl = process.env.REACT_APP_API_URL;
        if (!baseUrl) {
          throw new Error("❌ Missing REACT_APP_API_URL in .env file");
        }

        const response = await axios.get(`${baseUrl}/attendance/list`, {
          withCredentials: true, // ✅ ensures cookies/token pass if needed
        });

        // Handle unexpected data structure
        if (!Array.isArray(response.data)) {
          throw new Error("Unexpected response format: expected an array");
        }

        setRecords(response.data);
      } catch (err) {
        console.error("❌ Error fetching attendance:", err);
        setError(err.message || "Error fetching attendance records");
      } finally {
        setLoading(false);
      }
    };

    fetchAttendance();
  }, []);

  if (loading) {
    return <p className="loading-text">Loading attendance records...</p>;
  }

  if (error) {
    return (
      <div className="error-container">
        <h3>⚠️ Failed to load attendance records</h3>
        <p>{error}</p>
      </div>
    );
  }

  return (
    <div className="attendance-container">
      <h2 className="attendance-title gradient-text">📋 Attendance Records</h2>

      <table className="attendance-table">
        <thead>
          <tr>
            <th>ID</th>
            <th>Name</th>
            <th>Roll No</th>
            <th>Lecture</th>
            <th>Date</th>
            <th>Time</th>
          </tr>
        </thead>
        <tbody>
          {records.length > 0 ? (
            records.map((r) => (
              <tr key={r.id || r.rollNo}>
                <td>{r.id}</td>
                <td>{r.name || "—"}</td>
                <td>{r.rollNo}</td>
                <td>{r.lecture}</td>
                <td>{r.date}</td>
                <td>{r.time}</td>
              </tr>
            ))
          ) : (
            <tr>
              <td colSpan="6" className="no-records">
                No records found
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </div>
  );
};

export default AttendanceList;
