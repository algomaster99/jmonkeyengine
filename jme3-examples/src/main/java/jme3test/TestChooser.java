/*
 * Copyright (c) 2009-2021 jMonkeyEngine
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *
 * * Redistributions of source code must retain the above copyright
 *   notice, this list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright
 *   notice, this list of conditions and the following disclaimer in the
 *   documentation and/or other materials provided with the distribution.
 *
 * * Neither the name of 'jMonkeyEngine' nor the names of its contributors
 *   may be used to endorse or promote products derived from this software
 *   without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
 * TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR
 * PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package jme3test;

import com.jme3.app.LegacyApplication;
import com.jme3.app.SimpleApplication;
import com.jme3.system.JmeContext;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.HeadlessException;
import java.awt.Toolkit;
import java.awt.event.*;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;


/**
 * Class with a main method that displays a dialog to choose any jME demo to be
 * started.
 */
public class TestChooser {
    private static final Logger logger = Logger.getLogger(TestChooser.class
            .getName());

    private static final long serialVersionUID = 1L;

    /**
     * Only accessed from EDT
     */
    private List<Class<?>> selectedClass = null;
    private static boolean showSetting = false;

    private ExecutorService executorService;

    /**
     * Constructs a new TestChooser that is initially invisible.
     */
    public TestChooser() throws HeadlessException {
        // We do not need this for headless mode testing
        // super("TestChooser");
        /* This listener ends application when window is closed (x button on top right corner of test chooser).
         * @see issue#85 https://github.com/jMonkeyEngine/jmonkeyengine/issues/85
         */
        // setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
    }

    /**
     * @param classes
     *            vector that receives the found classes
     * @return classes vector, list of all the classes in a given package (must
     *         be found in classpath).
     */
    private void find(String packageName, boolean recursive,
            Set<Class<?>> classes) {

        // Translate the package name into an absolute path
        String name = packageName;
        if (!name.startsWith("/")) {
            name = "/" + name;
        }
        name = name.replace('.', '/');

        // Get a File object for the package
        packageName = packageName + ".";
        URI uri;
        FileSystem fileSystem = null;
        try {
            uri = this.getClass().getResource(name).toURI();
        } catch (URISyntaxException e) {
            throw new RuntimeException("Failed to load demo classes.", e);
        }

        // Special case if we are running from inside a JAR
        if ("jar".equalsIgnoreCase(uri.getScheme())) {
            try {
                fileSystem = FileSystems.newFileSystem(uri, Collections.emptyMap());
            } catch (IOException e) {
                throw new RuntimeException("Failed to load demo classes from JAR.", e);
            }
        }

        try {
            Path directory = Paths.get(uri);
            logger.log(Level.FINE, "Searching for Demo classes in \"{0}\".", directory.getFileName().toString());
            addAllFilesInDirectory(directory, classes, packageName, recursive);
        } catch (Exception e) {
            logger.logp(Level.SEVERE, this.getClass().toString(),
                    "find(pckgname, recursive, classes)", "Exception", e);
        } finally {
            if (fileSystem != null) {
                try {
                    fileSystem.close();
                } catch (IOException e) {
                    logger.log(Level.WARNING, "Failed to close JAR.", e);
                }
            }
        }
    }

    /**
     * Load a class specified by a file- or entry-name
     *
     * @param name
     *            name of a file or entry
     * @return class file that was denoted by the name, null if no class or does
     *         not contain a main method
     */
    private Class load(String name) {
        String classname = name.substring(0, name.length()
                - ".class".length());

        if (classname.startsWith("/")) {
            classname = classname.substring(1);
        }
        classname = classname.replace('/', '.');

        try {
            final Class<?> cls = Class.forName(classname);
            cls.getMethod("main", new Class[]{String[].class});
            if (!getClass().equals(cls)) {
                return cls;
            }
        } catch (NoClassDefFoundError // class has unresolved dependencies
                | ClassNotFoundException // class not in classpath
                | NoSuchMethodException // class does not have a main method
                | UnsupportedClassVersionError e) { // unsupported version
            return null;
        }
        return null;
    }

    /**
     * Used to descent in directories, loads classes via {@link #load}
     *
     * @param directory
     *            where to search for class files
     * @param allClasses
     *            add loaded classes to this collection
     * @param packageName
     *            current package name for the given directory
     * @param recursive
     *            true to descend into subdirectories
     */
    private void addAllFilesInDirectory(final Path directory,
            final Set<Class<?>> allClasses, final String packageName, final boolean recursive) {
        // Get the list of the files contained in the package
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, getFileFilter())) {
            for (Path file : stream) {
                // we are only interested in .class files
                if (Files.isDirectory(file)) {
                    if (recursive) {
                        String dir = file.getFileName().toString();
                        if (dir.charAt(dir.length()-1) == '/')
                            dir = dir.substring(0, dir.length()-1);
                        addAllFilesInDirectory(file, allClasses, packageName + dir + ".", true);
                    }
                } else {
                    Class<?> result = load(packageName + file.getFileName());
                    if (result != null && !allClasses.contains(result)) {
                        allClasses.add(result);
                    }
                }
            }
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Could not search the folder!", ex);
        }
    }

    /**
     * @return FileFilter for searching class files (no inner classes, only
     *         those with "Test" in the name)
     */
    private static DirectoryStream.Filter<Path> getFileFilter() {
        return new DirectoryStream.Filter<Path>() {

            @Override
            public boolean accept(Path entry) throws IOException {
                String fileName = entry.getFileName().toString();
                return (fileName.endsWith(".class")
                        && (fileName.contains("Test"))
                        && !fileName.contains("$"))
                        || (!fileName.startsWith(".") && Files.isDirectory(entry));
            }
        };
    }

    private void startApp(final List<Class<?>> appClass) {
        if (appClass == null || appClass.isEmpty()) {
            System.err.println("Error: Please select a test from the list");
            return;
        }
        try {
            executorService.submit(getAppRunner(appClass)).get();  // wait for completion
        } catch (Exception e) {
            System.err.println("Job interrupted: "+e);
        }
    }

    private Runnable getAppRunner(final List<Class<?>> appClass) {
        return new Runnable() {
            @Override
            public void run() {
                for (Class<?> clazz : appClass) {
                    try {
                        if (LegacyApplication.class.isAssignableFrom(clazz) && !clazz.getName().equals("TestMultiplesFilters")) {
                            Object app = clazz.getConstructor().newInstance();
                            final Method mainMethod = clazz.getMethod("start", JmeContext.Type.class);

                            mainMethod.invoke(app, JmeContext.Type.Headless);
                            Field contextField = LegacyApplication.class.getDeclaredField("context");
                            contextField.setAccessible(true);
                            JmeContext context = (JmeContext) contextField.get(app);
                            synchronized(context) {
                                context.wait();
                            }
                        } else {
                            final Method mainMethod = clazz.getMethod("main", (new String[0]).getClass());
                            mainMethod.invoke(clazz, new Object[]{new String[0]});
                        }
                        // wait for destroy
                        System.gc();
                    } catch (IllegalAccessException ex) {
                        logger.log(Level.SEVERE, "Cannot access constructor: " + clazz.getName(), ex);
                    } catch (IllegalArgumentException ex) {
                        logger.log(Level.SEVERE, "main() had illegal argument: " + clazz.getName(), ex);
                    } catch (InvocationTargetException ex) {
                        logger.log(Level.SEVERE, "main() method had exception: " + clazz.getName(), ex);
                    } catch (InstantiationException ex) {
                        logger.log(Level.SEVERE, "Failed to create app: " + clazz.getName(), ex);
                    } catch (NoSuchMethodException ex) {
                        logger.log(Level.SEVERE, "Test class doesn't have main method: " + clazz.getName(), ex);
                    } catch (Exception ex) {
                        logger.log(Level.SEVERE, "Cannot start test: " + clazz.getName(), ex);
                        ex.printStackTrace();
                    }
                }
            }
        };
    }

    private class FilteredJList extends JList<Class<?>> {
        private static final long serialVersionUID = 1L;

        private String filter;
        private ListModel originalModel;

        @Override
        @SuppressWarnings("unchecked")
        public void setModel(ListModel m) {
            originalModel = m;
            super.setModel(m);
        }

        @SuppressWarnings("unchecked")
        private void update() {
            if (filter == null || filter.length() == 0) {
                super.setModel(originalModel);
            }

            DefaultListModel v = new DefaultListModel();
            for (int i = 0; i < originalModel.getSize(); i++) {
                Object o = originalModel.getElementAt(i);
                String s = String.valueOf(o).toLowerCase();
                if (s.contains(filter)) {
                    v.addElement(o);
                }
            }
            super.setModel(v);
            if (v.getSize() == 1) {
                setSelectedIndex(0);
            }
            revalidate();
        }

        public String getFilter() {
            return filter;
        }

        public void setFilter(String filter) {
            this.filter = filter.toLowerCase();
            update();
        }
    }

    /**
     * Start the chooser.
     *
     * @param args
     *            command line parameters
     */
    public static void main(final String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
        }
        new TestChooser().start(args);
    }

    protected void start(String[] args) {
        executorService = new ThreadPoolExecutor(1, Integer.MAX_VALUE, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(), new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                return new Thread(r, "AppStarter");
            }
        });
        final Set<Class<?>> classes = new LinkedHashSet<>();
        addDisplayedClasses(classes);
        Iterator<Class<?>> i = classes.iterator();
        while (i.hasNext()){
            String name = i.next().getName();
            if (!contains(args, name))
                i.remove();
        }
        final List<Class<?>> selected = new ArrayList<Class<?>>();
        selected.addAll(classes);
        startApp(selected);
    }

    private static boolean contains(String[] args, String name){
        for (String packageName : args){
            if (name.contains(packageName))
                return true;
        }
        return false;
    }

    protected void addDisplayedClasses(Set<Class<?>> classes) {
        find("jme3test", true, classes);
    }

    private JPanel createSearchPanel(final FilteredJList classes) {
        JPanel search = new JPanel();
        search.setLayout(new BorderLayout());
        search.add(new JLabel("Choose a Demo to start:      Find: "),
                BorderLayout.WEST);
        final javax.swing.JTextField jtf = new javax.swing.JTextField();
        jtf.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void removeUpdate(DocumentEvent e) {
                classes.setFilter(jtf.getText());
            }

            @Override
            public void insertUpdate(DocumentEvent e) {
                classes.setFilter(jtf.getText());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                classes.setFilter(jtf.getText());
            }
        });
        jtf.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                selectedClass = classes.getSelectedValuesList();
                startApp(selectedClass);
            }
        });
        final JCheckBox showSettingCheck = new JCheckBox("Show Setting");
        showSettingCheck.setSelected(true);
        showSettingCheck.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                showSetting = showSettingCheck.isSelected();
            }
        });
        jtf.setPreferredSize(new Dimension(100, 25));
        search.add(jtf, BorderLayout.CENTER);
        search.add(showSettingCheck, BorderLayout.EAST);
        return search;
    }
}
