#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/CreatorLayer.hpp>
#include <Geode/modify/LevelSearchLayer.hpp>
#include <Geode/modify/LevelInfoLayer.hpp>
#include <Geode/modify/LevelCell.hpp>
#include <Geode/modify/LevelPage.hpp>
#include <Geode/modify/OptionsLayer.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/modify/LevelBrowserLayer.hpp>
#include <Geode/modify/AccountHelpLayer.hpp>
#include <ctime>
#include <chrono>
using namespace geode::prelude;

namespace {
int today() {
    auto t = std::time(nullptr);
    auto p = std::localtime(&t);
    if (!p) return 0;
    using namespace std::chrono;
    return int(sys_days{year{1900+p->tm_year}/(p->tm_mon+1)/p->tm_mday}.time_since_epoch().count());
}
// Balance is the last covered calendar date minus today's date.
int balance() {
    auto mod = Mod::get();
    int d = today();
    int high = mod->getSavedValue<int>("last-day",0);
    if (!d && !high) return -1;
    if (d > high) {
        high = d;
        mod->setSavedValue("last-day",d);
        if (!mod->getSavedValue<int>("covered",0))
            mod->setSavedValue("covered",d-1);
        mod->saveData();
    }
    return mod->getSavedValue<int>("covered",high-1)-high;
}
bool locked() { return balance()<0; }
std::string score(int n) { return fmt::format("{}{}",n>0?"+":"",n); }
void popup() {
    int n = balance();
    auto body = fmt::format("Sold   <cy>{}</c>\n{}\n<cl>+1</c> pentru fiecare Demon nou.\n<cr>-1</c> la miezul noptii.",score(n),
        n<0?"<cr>Doar Demoni!</c> Apasa Creator.":n==0?"<cg>Esti la zi!</c>":"<cg>Ai zile de rezerva!</c>");
    auto a=FLAlertLayer::create(nullptr,"Demon Debt",body.c_str(),"OK",nullptr,320.f);
    auto s=CCDirector::sharedDirector()->getWinSize();
    auto face=GJDifficultySprite::create(6,GJDifficultyName::Short);
    if (face) {
        face->setScale(.84f);
        face->setPosition({s.width/2-102,s.height/2+57});
        a->m_mainLayer->addChild(face,20);
    }
    a->show();
}
bool demon(GJGameLevel* l) {
    return l && (l->m_levelType==GJLevelType::Saved || l->m_levelType==GJLevelType::SearchResult)
        && l->m_levelID.value()>0 && l->m_demon.value()!=0 && l->m_stars.value()==10;
}
std::string key(int id) { return fmt::format("clear-{}",id); }
bool fresh(GJGameLevel* l) {
    if (!demon(l) || l->m_normalPercent.value()>=100) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    if (Mod::get()->getSavedValue<bool>(key(id),false) ||
        stats->hasCompletedOnlineLevel(id) || stats->hasCompletedDemonLevel(l)
        || stats->hasCompletedLevel(l)) return false;
    auto saved=GameLevelManager::sharedState()->getSavedLevel(id);
    return !saved || saved->m_normalPercent.value()<100;
}
bool block(GJGameLevel* l) {
    if (!locked() || fresh(l)) return false;
    popup(); return true;
}
bool shown=false;
}
#define GUARD(Base,Name) void Name(CCObject* sender) { if(locked()) return popup(); Base::Name(sender); }
class $modify(DebtMenu,MenuLayer) {
    bool init(){
        if(!MenuLayer::init()) return false;
        if(!shown) {
            shown=true;
            this->scheduleOnce(schedule_selector(DebtMenu::welcome),.45f);
        }
        this->schedule(schedule_selector(DebtMenu::tick),1.f);
        return true;
    }
    void welcome(float){popup();}
    void tick(float){
        int previous=Mod::get()->getSavedValue<int>("last-day",0);
        balance();
        if(previous && previous<Mod::get()->getSavedValue<int>("last-day",0)) popup();
    }
    GUARD(MenuLayer,onPlay)
    GUARD(MenuLayer,onGarage)
    GUARD(MenuLayer,onMyProfile)
    GUARD(MenuLayer,onDaily)
    GUARD(MenuLayer,onStats)
    GUARD(MenuLayer,onAchievements)
    GUARD(MenuLayer,onOptions)
    GUARD(MenuLayer,onMoreGames)
    GUARD(MenuLayer,onRobTop)
    GUARD(MenuLayer,onFacebook)
    GUARD(MenuLayer,onTwitter)
    GUARD(MenuLayer,onYouTube)
    GUARD(MenuLayer,onDiscord)
    GUARD(MenuLayer,onTwitch)
};
class $modify(DebtCreator,CreatorLayer) {
    GUARD(CreatorLayer,onMyLevels)
    GUARD(CreatorLayer,onSavedLevels)
    GUARD(CreatorLayer,onDailyLevel)
    GUARD(CreatorLayer,onWeeklyLevel)
    GUARD(CreatorLayer,onEventLevel)
    GUARD(CreatorLayer,onGauntlets)
    GUARD(CreatorLayer,onMapPacks)
    GUARD(CreatorLayer,onTopLists)
    GUARD(CreatorLayer,onFeaturedLevels)
    GUARD(CreatorLayer,onPaths)
    GUARD(CreatorLayer,onChallenge)
    GUARD(CreatorLayer,onLeaderboards)
    GUARD(CreatorLayer,onSecretVault)
    GUARD(CreatorLayer,onTreasureRoom)
    GUARD(CreatorLayer,onAdventureMap)
    GUARD(CreatorLayer,onMultiplayer)
};
class $modify(DebtAccount,OptionsLayer) { GUARD(OptionsLayer,onAccount) };
class $modify(DebtPage,LevelPage) { GUARD(LevelPage,onPlay) };
class $modify(DebtSearch,LevelSearchLayer) {
    GJSearchObject* getSearchObject(SearchType type,gd::string query){
        auto o=LevelSearchLayer::getSearchObject(type,query);
        if(o && locked()){
            o->m_difficulty="-2";
            o->m_starFilter=true;
            o->m_noStarFilter=false;
            o->m_completedFilter=false;
            o->m_uncompletedFilter=true;
            o->m_searchMode=0;
        }
        return o;
    }
    GUARD(LevelSearchLayer,onSearchUser)
    GUARD(LevelSearchLayer,onSearchMode)
    void toggleDifficulty(CCObject* s){
        if(locked() && s && s->getTag()!=-2 && s->getTag()!=6) return popup();
        LevelSearchLayer::toggleDifficulty(s);
    }
};
class $modify(DebtBrowser,LevelBrowserLayer) {
    void setupLevelBrowser(CCArray* items) {
        if (!items || !locked()) return LevelBrowserLayer::setupLevelBrowser(items);
        auto visible=CCArray::create();
        for(unsigned i=0;i<items->count();++i) {
            auto item=items->objectAtIndex(i);
            auto level=typeinfo_cast<GJGameLevel*>(item);
            if(level && fresh(level)) visible->addObject(item);
        }
        LevelBrowserLayer::setupLevelBrowser(visible);
    }
};
class $modify(DebtUnlink,AccountHelpLayer) {
    GUARD(AccountHelpLayer,onUnlink)
    GUARD(AccountHelpLayer,onReLogin)
};
class $modify(DebtCell,LevelCell) {
    void onClick(CCObject* s){ if(!block(m_level)) LevelCell::onClick(s); }
};
class $modify(DebtInfo,LevelInfoLayer) {
    void onPlay(CCObject* s){ if(!block(m_level)) LevelInfoLayer::onPlay(s); }
#ifndef GEODE_IS_WINDOWS
    GUARD(LevelInfoLayer,onClone)
    GUARD(LevelInfoLayer,onPlayReplay)
#endif
    GUARD(LevelInfoLayer,onViewProfile)
    GUARD(LevelInfoLayer,onGarage)
};
class $modify(DebtPlay,PlayLayer) {
    struct Fields { int candidate=0; };
    bool init(GJGameLevel* l,bool replay,bool skip){
        bool eligible=!replay && fresh(l);
        if(!PlayLayer::init(l,replay,skip)) return false;
        if(eligible) m_fields->candidate=l->m_levelID.value();
        return true;
    }
    void onEnterTransitionDidFinish() override {
        PlayLayer::onEnterTransitionDidFinish();
        if(locked() && !demon(m_level))
            this->scheduleOnce(schedule_selector(DebtPlay::leave),.1f);
    }
    void leave(float){ if(locked() && !demon(m_level)) this->onQuit(); }
    void levelComplete(){
        int id=m_fields->candidate;
        bool valid=id && demon(m_level) && id==m_level->m_levelID.value()
            && !m_isPracticeMode && !m_isTestMode && !m_useReplay;
        PlayLayer::levelComplete();
        if(!valid || m_level->m_normalPercent.value()<100) return;
        auto mod=Mod::get();
        if(mod->getSavedValue<bool>(key(id),false)) return;
        balance();
        mod->setSavedValue(key(id),true);
        mod->setSavedValue("covered",mod->getSavedValue<int>("covered")+1);
        m_fields->candidate=0;
        mod->saveData();
        Notification::create(fmt::format("Demon +1   |   Sold {}",score(balance())),NotificationIcon::Success)->show();
    }
};
