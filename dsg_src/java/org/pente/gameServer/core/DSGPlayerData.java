/**
 * DSGPlayerData.java
 * Copyright (C) 2001 Dweebo's Stone Games (http://www.pente.org/)
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or any later version.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, you can find it online at
 * http://www.gnu.org/copyleft/gpl.txt
 */

package org.pente.gameServer.core;

import java.awt.*;
import java.util.Date;
import java.util.Vector;

public interface DSGPlayerData extends Cloneable, java.io.Serializable {

    public void setPlayerID(long pid);

    public long getPlayerID();

    public void setName(String name);

    public String getName();

    public void setNameColor(Color nameColor);

    public Color getNameColor();

    public void setNameColorRGB(int color);

    public int getNameColorRGB();

    /** The stored choice, see {@link NameEffect}. */
    public void setNameEffectChoice(int choice);

    public int getNameEffectChoice();

    /** The effect to draw now, {@link NameEffect#NONE} without an active subscription that includes it. */
    public int getNameEffect();

    public boolean hasPlayerDonated();

    public void setSubscriberLevel(int subscriberLevel);

    public int getSubscriberLevel();

    public boolean getShowAds();

    public boolean getUnlimitedTBGames();

    public boolean getUnlimitedMobileTBGames();

    public boolean getDatabaseAccess();

    public Date getSubscriptionExpiration();

    /** The earliest end among the paid rows that count now, null without one. */
    public Date getNextLevelChange();

    public void setShowAds(boolean showAds);

    public void setUnlimitedTBGames(boolean unlimitedTBGames);

    public void setUnlimitedMobileTBGames(boolean unlimitedMobileTBGames);

    public void setDatabaseAccess(boolean databaseAccess);

    public void setSubscriptionExpiration(Date expirationDate);

    public void setNextLevelChange(Date nextLevelChange);

    public boolean showAds();

    public boolean unlimitedTBGames();

    public boolean unlimitedMobileTBGames();

    public boolean databaseAccess();

    public void setPassword(String password);

    public String getPassword();

    public void setEmail(String email);

    public String getEmail();

    public void setEmailValid(boolean valid);

    public boolean getEmailValid();

    public void setEmailVisible(boolean visible);

    public boolean getEmailVisible();

    public void setLocation(String location);

    public String getLocation();

    public static final char UNKNOWN = 'U';
    public static final char MALE = 'M';
    public static final char FEMALE = 'F';

    public void setSex(char sex);

    public char getSex();

    public void setAge(int age);

    public int getAge();

    public void setHomepage(String homepage);

    public String getHomepage();

    public void setLogins(int logins);

    public int getLogins();

    public void setLastLoginDate(Date lastLoginDate);

    public Date getLastLoginDate();

    public void loginSuccessful();

    public void setRegisterDate(Date registerDate);

    public Date getRegisterDate();

    public void deRegister(char status);

    public void setDeRegisterDate(Date deregisterDate);

    public Date getDeRegisterDate();

    public void setHashCode(String hashCode);

    public String getHashCode();

    public static final char ACTIVE = 'A';
    public static final char DEACTIVE = 'D';
    public static final char SPEED = 'S';
    public static final char CHEATER = 'C';

    public void setStatus(char status);

    public char getStatus();

    public boolean isActive();

    public boolean isOldSpeedAccount();

    public void setLastUpdateDate(Date lastUpdateDate);

    public Date getLastUpdateDate();

    public static final char HUMAN = 'H';
    public static final char COMPUTER = 'C';

    public void setPlayerType(char type);

    public char getPlayerType();

    public boolean isHuman();

    public boolean isComputer();

    public void setAdmin(boolean admin);

    public boolean isAdmin();

    public void setGuest(boolean guest);

    public boolean isGuest();

    public void addPlayerGameData(DSGPlayerGameData gameData);

    public void setPlayerGameData(DSGPlayerGameData gameData);

    public DSGPlayerGameData getPlayerGameData(int game);

    public DSGPlayerGameData getPlayerGameData(int game, boolean computer);

    public Vector<DSGPlayerGameData> getAllPlayerGameData();

    public boolean hasPlayerPlayed();

    public int getTotalGames();

    public Object clone();

    public boolean hasAvatar();

    public byte[] getAvatar();

    public void setAvatar(byte[] avatar);

    public String getAvatarContentType();

    public void setAvatarContentType(String contentType);

    public void setAvatarLastModified(long lastModified);

    public long getAvatarLastModified();

    public String getNote();

    public void setNote(String note);

    public int getTourneyWinner();

    public void setTimezone(String zone);

    public String getTimezone();

    public boolean isMobileAdult();

    public void setMobileAdult(boolean isAdult);

    /** UNDER_13, 13_15, 16_17, 18_PLUS or null when unknown. */
    public String getMobileAgeBand();

    public void setMobileAgeBand(String band);

    /** Parent's pid when this player is a kid account; null otherwise. */
    public Long getParentPid();

    public void setParentPid(Long parentPid);
}