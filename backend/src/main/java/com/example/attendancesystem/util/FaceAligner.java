package com.example.attendancesystem.util;

import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.global.opencv_imgproc;

public class FaceAligner {

    // Reference points (ArcFace template reduced to 3 points for getAffineTransform)
    private static final double[][] TEMPLATE = {
            {38.2946, 51.6963},  // left eye
            {73.5318, 51.5014},  // right eye
            {56.0252, 71.7366}   // nose
    };

    public static Mat alignFace(Mat image, float[] landmarks) {
        if (landmarks.length < 10) {
            throw new IllegalArgumentException("Need 5 landmarks (10 values). Got: " + landmarks.length);
        }

        // Pick 3 source landmarks: left eye, right eye, nose
        Point2f srcPoints = new Point2f(3);
        srcPoints.position(0).x(landmarks[0]).y(landmarks[1]); // left eye
        srcPoints.position(1).x(landmarks[2]).y(landmarks[3]); // right eye
        srcPoints.position(2).x(landmarks[4]).y(landmarks[5]); // nose

        // Destination points
        Point2f dstPoints = new Point2f(3);
        for (int i = 0; i < 3; i++) {
            dstPoints.position(i).x((float) TEMPLATE[i][0]);
            dstPoints.position(i).y((float) TEMPLATE[i][1]);
        }

        // Get affine transform
        Mat transform = opencv_imgproc.getAffineTransform(srcPoints, dstPoints);

        // Warp to 112x112
        Mat aligned = new Mat();
        opencv_imgproc.warpAffine(image, aligned, transform, new Size(112, 112));

        return aligned;
    }
}
