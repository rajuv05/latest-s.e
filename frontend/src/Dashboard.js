import React, { useState, useEffect } from "react";
import { useNavigate } from "react-router-dom";
import { motion } from "framer-motion";
import {
  CalendarDays,
  BarChart3,
  Camera,
  UserPlus,
  LogOut,
  Sun,
  Moon,
} from "lucide-react";
import "./Dashboard.css";

function Dashboard() {
  const navigate = useNavigate();
  const username = localStorage.getItem("username") || "User";

  const [theme, setTheme] = useState("dark");

  // Load saved theme from localStorage on mount
  useEffect(() => {
    const savedTheme = localStorage.getItem("theme") || "dark";
    setTheme(savedTheme);
  }, []);

  // Save theme to localStorage whenever it changes
  useEffect(() => {
    localStorage.setItem("theme", theme);
  }, [theme]);

  const handleLogout = () => {
    localStorage.clear();
    navigate("/");
  };

  const ActionButton = ({ onClick, icon: Icon, title, desc }) => (
    <motion.div
      whileHover={{ y: -6, scale: 1.05 }}
      whileTap={{ scale: 0.97 }}
      className="action-card"
      onClick={onClick}
    >
      <div className="icon-wrapper">
        <Icon className="action-icon" />
      </div>
      <div className="action-text">
        <h3>{title}</h3>
        <p>{desc}</p>
      </div>
    </motion.div>
  );

  return (
    <div className={`dashboard-root ${theme}`}>
      {/* Theme Toggle */}
      <button
        className="theme-toggle"
        onClick={() => setTheme(theme === "dark" ? "light" : "dark")}
      >
        {theme === "dark" ? (
          <Sun size={20} color="#facc15" />
        ) : (
          <Moon size={20} color="#0f172a" />
        )}
      </button>

      <motion.div
        initial={{ opacity: 0, y: 40 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.6, ease: "easeOut" }}
        className="dashboard-card"
      >
        <h1 className="welcome-text">👋 Hey {username},</h1>
        <p className="subtitle">Manage your Face Recognition Attendance System</p>

        <div className="actions-grid">
          <ActionButton
            onClick={() => navigate("/attendance-list")}
            icon={BarChart3}
            title="View Attendance"
            desc="Check daily & monthly records"
          />
          <ActionButton
            onClick={() => navigate("/attendance-dashboard")}
            icon={CalendarDays}
            title="Dashboard"
            desc="Visualize trends & stats"
          />
          <ActionButton
            onClick={() => navigate("/scanner")}
            icon={Camera}
            title="Open Scanner"
            desc="Mark attendance instantly"
          />
          <ActionButton
            onClick={() => navigate("/add-samples")}
            icon={UserPlus}
            title="Add Face Samples"
            desc="Register new users easily"
          />
        </div>

        <motion.button
          whileHover={{ scale: 1.05 }}
          whileTap={{ scale: 0.95 }}
          className="logout-btn"
          onClick={handleLogout}
        >
          <LogOut className="logout-icon" /> Logout
        </motion.button>
      </motion.div>
    </div>
  );
}

export default Dashboard;
